package frb.axeron.manager.ui.util

import android.util.Log
import frb.axeron.api.Axeron
import frb.axeron.shell.Axsh
import kotlin.concurrent.thread

/** What a process is, which decides its icon in Process Manager. */
enum class ProcKind {
    /** Kernel thread (child of kthreadd): no userspace, no cmdline. */
    KERNEL,

    /** Original Android / Linux process (init services, HALs, system_server...). */
    NATIVE,

    /** An installed app's process. */
    APP,

    /** Something that runs at shell level (`sh`, adb shell, Axeron shell commands). */
    SHELL,

    /** Something that runs as root through su / Magisk / KernelSU / Axeron root. */
    SU,
}

/** One row of /proc, as read from the server. */
data class RawProc(
    val pid: Int,
    val ppid: Int,
    val comm: String,
    val state: Char,
    /** utime + stime, in clock ticks. */
    val ticks: Long,
    val startTicks: Long,
    val threads: Int,
    val rssPages: Long,
    val uid: Int,
    /** SELinux domain, e.g. `surfaceflinger` of `u:r:surfaceflinger:s0`; null when unknown. */
    val domain: String?,
    /** argv[0] as the native helper read it; null when only the shell scripts ran. */
    val argv0: String? = null,
)

/** The process list plus the CLOCK_MONOTONIC instant (in nanoTime terms) it was read at. */
data class ProcSnapshot(
    val procs: List<RawProc>,
    val takenAtNanos: Long,
)

/** Everything the detail dialog shows about one process. */
data class ProcDetail(
    val pid: Int,
    val ppid: Int,
    val state: String,
    val exe: String,
    val cmdline: String,
    val pssKb: Long?,
    val rssKb: Long?,
    val shrKb: Long?,
    val swapKb: Long?,
    val groups: String,
    val cpuset: String,
    val cgroup: String,
    val cpus: String,
    val oomAdj: String,
    val oomScoreAdj: String,
    val threads: Int,
)

/**
 * Reads the process list through the Axeron server, as the server's uid sees /proc (root or
 * shell: every process, where the app itself only sees its own).
 *
 * Preferred path: `libaxps.so`, a small native helper run from the app's lib dir. One exec
 * walks /proc once and returns every row with its uid, SELinux domain and argv[0]; `info <pid>`
 * does the same for the detail dialog. The memory numbers there come from smaps_rollup, else
 * from summing smaps, and the caller asks dumpsys when neither could be read.
 *
 * Fallback when the helper is missing or cannot run: two forks however many processes there
 * are (one `cat` over every /proc/PID/stat and one `ls -ldnZ` over the /proc/PID directories),
 * with the executable names of processes not seen before read separately and cached by the
 * caller.
 */
object ProcessReader {
    private const val TAG = "ProcessReader"
    private const val HELPER_MAGIC = "#AXPS"
    private const val HELPER_MAX_FAILURES = 2

    private val DUMPSYS_TOTAL_PSS = Regex("TOTAL PSS:\\s*(\\d+)")
    private val DUMPSYS_TOTAL_ROW = Regex("^\\s*TOTAL\\s+(\\d+)", RegexOption.MULTILINE)

    @Volatile
    private var helperPath: String? = null

    @Volatile
    private var helperFailures = 0

    private val SNAPSHOT_SCRIPT = """
exec 2>/dev/null
echo '#STAT'
cat /proc/[0-9]*/stat
echo '#OWN'
ls -ldnZ /proc/[0-9]* || ls -ldn /proc/[0-9]*
"""

    /**
     * argv[0] of each pid in "$@", one `pid<TAB>argv0` line each. mksh's `read -d` takes the
     * first NUL-terminated word without a fork; without it `tr` (a fork per pid) does.
     */
    private val NAMES_SCRIPT = """
exec 2>/dev/null
t=${'$'}(echo 'a:b' | { IFS= read -r -d ':' x; echo "${'$'}x"; })
for p in "${'$'}@"; do
  a=
  if [ "${'$'}t" = a ]; then
    IFS= read -r -d '' a < /proc/${'$'}p/cmdline
  else
    a=${'$'}(tr '\0' ' ' < /proc/${'$'}p/cmdline)
    a=${'$'}{a%% *}
  fi
  printf '%s\t%s\n' "${'$'}p" "${'$'}a"
done
"""

    /**
     * Full command line of each pid in "$@", one `pid<TAB>cmdline` line each (arguments joined
     * by a space). Same no-fork `read -d` trick as [NAMES_SCRIPT], `tr` when it is missing.
     */
    private val CMDLINES_SCRIPT = """
exec 2>/dev/null
t=${'$'}(echo 'a:b' | { IFS= read -r -d ':' x; echo "${'$'}x"; })
for p in "${'$'}@"; do
  a=
  if [ "${'$'}t" = a ]; then
    while IFS= read -r -d '' w; do a="${'$'}a ${'$'}w"; done < /proc/${'$'}p/cmdline
  else
    a=${'$'}(tr '\0' ' ' < /proc/${'$'}p/cmdline)
  fi
  printf '%s\t%s\n' "${'$'}p" "${'$'}a"
done
"""

    private val DETAIL_SCRIPT = """
exec 2>/dev/null
p=${'$'}1
echo '#STATUS'; cat /proc/${'$'}p/status
echo '#CMDLINE'; tr '\0' ' ' < /proc/${'$'}p/cmdline; echo
echo '#EXE'; readlink /proc/${'$'}p/exe
echo '#CGROUP'; cat /proc/${'$'}p/cgroup
echo '#CPUSET'; cat /proc/${'$'}p/cpuset
echo '#OOMADJ'; cat /proc/${'$'}p/oom_adj
echo '#OOMSCORE'; cat /proc/${'$'}p/oom_score_adj
echo '#SMAPS'; grep -E '^(Pss|Rss|Swap):' /proc/${'$'}p/smaps_rollup
echo '#STATM'; cat /proc/${'$'}p/statm
"""

    /** Points the reader at `libaxps.so`; null leaves everything to the shell scripts. */
    fun useHelper(path: String?) {
        helperPath = path
        helperFailures = 0
    }

    /** Runs the helper with [args]; null when it is unset, gave up, or printed something else. */
    private fun runHelper(vararg args: String): String? {
        val exe = helperPath ?: return null
        if (helperFailures >= HELPER_MAX_FAILURES) return null
        if (!Axeron.pingBinder()) return null
        val out = exec(arrayOf(exe, *args))
        if (out != null && out.startsWith(HELPER_MAGIC)) {
            helperFailures = 0
            return out
        }
        helperFailures++
        return null
    }

    /** Runs [script] on the server; null when the server cannot be asked. */
    private fun run(script: String, vararg args: String): String? =
        exec(arrayOf("/system/bin/sh", "-c", script, "sh", *args))

    /** Runs [argv] on the server and returns what it printed; null when it cannot be asked. */
    private fun exec(argv: Array<String>): String? {
        if (!Axeron.pingBinder()) return null
        return try {
            val process = Axsh.exec(argv, null, null)
            runCatching { process.outputStream.close() }
            // Drained apart so a chatty stderr can never stall the shell.
            thread(isDaemon = true, name = "ProcReadErr") {
                runCatching { process.errorStream.readBytes() }
            }
            val out = process.inputStream.bufferedReader().readText()
            process.waitFor()
            runCatching { process.inputStream.close() }
            out
        } catch (e: Throwable) {
            Log.w(TAG, "exec failed: ${e.message}")
            null
        }
    }

    /** Every live process, or null when the server could not be asked. */
    fun snapshot(): ProcSnapshot? {
        val text = runHelper("list")
        if (text != null) {
            val parsed = parseHelperSnapshot(text)
            if (parsed != null) return parsed
        }
        return scriptSnapshot()
    }

    private fun parseHelperSnapshot(text: String): ProcSnapshot? {
        val header = text.substringBefore('\n').trim().split(' ')
        if (header.size < 3 || header[0] != HELPER_MAGIC) return null
        val takenAt = header[2].toLongOrNull() ?: return null

        val rows = ArrayList<RawProc>(1024)
        for (line in text.lineSequence().drop(1)) {
            parseHelperRow(line)?.let { rows.add(it) }
        }
        return if (rows.isEmpty()) null else ProcSnapshot(rows, takenAt)
    }

    private fun parseHelperRow(line: String): RawProc? {
        if (line.isEmpty()) return null
        val f = line.split('\t')
        if (f.size < 11) return null
        val pid = f[0].toIntOrNull() ?: return null
        return RawProc(
            pid = pid,
            ppid = f[1].toIntOrNull() ?: 0,
            comm = f[9],
            state = f[2].firstOrNull() ?: '?',
            ticks = f[3].toLongOrNull() ?: 0L,
            startTicks = f[4].toLongOrNull() ?: 0L,
            threads = f[5].toIntOrNull() ?: 1,
            rssPages = f[6].toLongOrNull() ?: 0L,
            uid = f[7].toIntOrNull() ?: -1,
            domain = f[8].takeIf { it.isNotEmpty() && it != "-" },
            argv0 = f[10],
        )
    }

    private fun scriptSnapshot(): ProcSnapshot? {
        val text = run(SNAPSHOT_SCRIPT) ?: return null

        val rows = ArrayList<RawProc>()
        val owners = HashMap<Int, Pair<Int, String?>>()

        var section = ""
        for (line in text.lineSequence()) {
            when {
                line == "#STAT" -> section = "stat"
                line == "#OWN" -> section = "own"
                section == "stat" -> parseStat(line)?.let { rows.add(it) }
                section == "own" -> parseOwner(line)?.let { owners[it.first] = it.second to it.third }
            }
        }

        val procs = rows.map { raw ->
            val owner = owners[raw.pid]
            raw.copy(uid = owner?.first ?: -1, domain = owner?.second)
        }
        return ProcSnapshot(procs, System.nanoTime())
    }

    private fun parseStat(line: String): RawProc? {
        val open = line.indexOf('(')
        val close = line.lastIndexOf(')')
        if (open <= 0 || close < open) return null
        val pid = line.substring(0, open).trim().toIntOrNull() ?: return null
        val comm = line.substring(open + 1, close)
        // After ")": field 3 (state) is index 0, so field n is index n-3.
        val f = line.substring(close + 1).trim().split(' ')
        if (f.size < 22) return null
        return RawProc(
            pid = pid,
            ppid = f[1].toIntOrNull() ?: 0,
            comm = comm,
            state = f[0].firstOrNull() ?: '?',
            ticks = (f[11].toLongOrNull() ?: 0L) + (f[12].toLongOrNull() ?: 0L),
            startTicks = f[19].toLongOrNull() ?: 0L,
            threads = f[17].toIntOrNull() ?: 1,
            rssPages = f[21].toLongOrNull() ?: 0L,
            uid = -1,
            domain = null,
        )
    }

    /** `dr-xr-xr-x 9 0 0 u:r:init:s0 0 2026-01-01 00:00 /proc/1` -> pid, uid, domain. */
    private fun parseOwner(line: String): Triple<Int, Int, String?>? {
        val t = line.trim().split(Regex("\\s+"))
        if (t.size < 4) return null
        val pid = t.last().removePrefix("/proc/").toIntOrNull() ?: return null
        val uid = t[2].toIntOrNull() ?: return null
        val context = t.firstOrNull { it.startsWith("u:") && it.count { c -> c == ':' } >= 3 }
        val domain = context?.split(':')?.getOrNull(2)
        return Triple(pid, uid, domain)
    }

    /** pid -> argv[0] for [pids] (empty for kernel threads and vanished processes). */
    fun argv0(pids: List<Int>): Map<Int, String> {
        val result = HashMap<Int, String>()
        for (chunk in pids.chunked(150)) {
            val text = run(NAMES_SCRIPT, *chunk.map { it.toString() }.toTypedArray()) ?: continue
            for (line in text.lineSequence()) {
                val tab = line.indexOf('\t')
                if (tab <= 0) continue
                val pid = line.substring(0, tab).toIntOrNull() ?: continue
                result[pid] = line.substring(tab + 1).trim()
            }
        }
        return result
    }

    /** pid -> full command line for [pids] (empty for kernel threads and vanished processes). */
    fun cmdlines(pids: List<Int>): Map<Int, String> {
        val result = HashMap<Int, String>()
        for (chunk in pids.chunked(100)) {
            val text = run(CMDLINES_SCRIPT, *chunk.map { it.toString() }.toTypedArray()) ?: continue
            for (line in text.lineSequence()) {
                val tab = line.indexOf('\t')
                if (tab <= 0) continue
                val pid = line.substring(0, tab).toIntOrNull() ?: continue
                result[pid] = line.substring(tab + 1).trim()
            }
        }
        return result
    }

    fun detail(pid: Int, pageSize: Long): ProcDetail? {
        val text = runHelper("info", pid.toString()) ?: run(DETAIL_SCRIPT, pid.toString()) ?: return null
        val sections = HashMap<String, StringBuilder>()
        var current: StringBuilder? = null
        for (line in text.lineSequence()) {
            if (line.startsWith("#") && line.length > 1 && line.drop(1).all { it.isUpperCase() }) {
                current = sections.getOrPut(line) { StringBuilder() }
            } else {
                current?.append(line)?.append('\n')
            }
        }
        fun sec(name: String) = sections["#$name"]?.toString()?.trim().orEmpty()

        val status = sec("STATUS").lineSequence()
            .mapNotNull { l -> l.indexOf(':').takeIf { it > 0 }?.let { l.substring(0, it) to l.substring(it + 1).trim() } }
            .toMap()
        if (status.isEmpty()) return null // gone, or not readable

        fun kb(value: String?): Long? = value?.substringBefore(' ')?.toLongOrNull()
        val smaps = sec("SMAPS").lineSequence()
            .mapNotNull { l -> l.indexOf(':').takeIf { it > 0 }?.let { l.substring(0, it) to l.substring(it + 1).trim() } }
            .toMap()
        val statm = sec("STATM").split(' ')
        val sharedPages = statm.getOrNull(2)?.toLongOrNull()

        val groups = status["Groups"].orEmpty().split(' ').filter { it.isNotEmpty() }
            .joinToString(", ") { gid -> gid.toIntOrNull()?.let { groupName(it) } ?: gid }

        return ProcDetail(
            pid = pid,
            ppid = status["PPid"]?.toIntOrNull() ?: 0,
            state = status["State"].orEmpty(),
            exe = sec("EXE"),
            cmdline = sec("CMDLINE"),
            pssKb = kb(smaps["Pss"]),
            rssKb = kb(smaps["Rss"]) ?: kb(status["VmRSS"]),
            shrKb = sharedPages?.let { it * pageSize / 1024 },
            swapKb = kb(smaps["Swap"]) ?: kb(status["VmSwap"]),
            groups = groups,
            cpuset = sec("CPUSET"),
            cgroup = sec("CGROUP"),
            cpus = status["Cpus_allowed_list"].orEmpty(),
            oomAdj = sec("OOMADJ"),
            oomScoreAdj = sec("OOMSCORE"),
            threads = status["Threads"]?.toIntOrNull() ?: 1,
        )
    }

    /**
     * PSS in kB of [pid] as `dumpsys meminfo` reports it, for when /proc would not give it (the
     * server runs as shell and the process belongs to another uid, or the kernel has no
     * smaps_rollup). The system server reads the memory maps, so this works wherever dumpsys
     * does, at the price of a few hundred milliseconds. Null when it could not be read.
     */
    fun pssFromDumpsys(pid: Int): Long? {
        val text = run("dumpsys meminfo \"\$1\"", pid.toString()) ?: return null
        val total = DUMPSYS_TOTAL_PSS.find(text) ?: DUMPSYS_TOTAL_ROW.find(text) ?: return null
        return total.groupValues[1].toLongOrNull()
    }

    /** Sends [signal] (TERM / KILL) to [pid] through the server. */
    fun kill(pid: Int, signal: String): Boolean {
        // Never 0, 1 or -1: that would reach every process or init.
        if (pid <= 1) return false
        if (signal != "TERM" && signal != "KILL") return false
        return try {
            if (!Axeron.pingBinder()) return false
            val p = Axsh.exec(arrayOf("/system/bin/sh", "-c", "kill -s $signal $pid"), null, null)
            runCatching { p.outputStream.close() }
            val code = p.waitFor()
            runCatching { p.inputStream.close() }
            runCatching { p.errorStream.close() }
            code == 0
        } catch (e: Throwable) {
            Log.w(TAG, "kill $pid: ${e.message}")
            false
        }
    }

    // ---------------------------------------------------------------------------------------
    // Classification
    // ---------------------------------------------------------------------------------------

    private val SU_DOMAINS = setOf("su", "magisk", "ksu", "kernelsu", "supersu", "sudaemon", "su_daemon", "apatch")
    private val SHELL_NAMES = setOf("sh", "ash", "bash", "mksh", "dash", "busybox", "toybox")

    /**
     * Icon class of a process. Root things that were not started by Android itself (the su
     * domains, or a shell running as root) are [ProcKind.SU]; shell uid, the shell domain or a
     * process named `sh` are [ProcKind.SHELL]; the rest of init's tree is [ProcKind.NATIVE].
     */
    fun classify(raw: RawProc, name: String, isApp: Boolean): ProcKind {
        val domain = raw.domain
        val shellNamed = name in SHELL_NAMES || raw.comm in SHELL_NAMES
        return when {
            raw.pid == 2 || raw.ppid == 2 -> ProcKind.KERNEL
            raw.uid == 0 && ((domain != null && domain in SU_DOMAINS) || domain == "shell" || shellNamed) -> ProcKind.SU
            raw.uid == 2000 || domain == "shell" || shellNamed -> ProcKind.SHELL
            isApp -> ProcKind.APP
            else -> ProcKind.NATIVE
        }
    }

    fun ownerName(uid: Int): String = when {
        uid < 0 -> "?"
        uid == 0 -> "root"
        uid == 1000 -> "system"
        uid == 1001 -> "radio"
        uid == 2000 -> "shell"
        uid == 9999 -> "nobody"
        uid >= 10000 -> "u${uid / 100000}_a${uid % 100000 - 10000}"
        else -> uid.toString()
    }

    private val GROUP_NAMES = mapOf(
        1000 to "system", 1001 to "radio", 1002 to "bluetooth", 1003 to "graphics",
        1004 to "input", 1005 to "audio", 1006 to "camera", 1007 to "log",
        1008 to "compass", 1009 to "mount", 1010 to "wifi", 1013 to "media",
        1015 to "sdcard_rw", 1021 to "gps", 1023 to "media_rw", 1024 to "mtp",
        1026 to "drmrpc", 1028 to "sdcard_r", 1032 to "verity_rw", 1036 to "log",
        1065 to "reserved_disk", 2000 to "shell", 2001 to "cache", 2002 to "diag",
        3001 to "net_bt_admin", 3002 to "net_bt", 3003 to "inet", 3004 to "net_raw",
        3005 to "net_admin", 3009 to "readproc", 3010 to "wakelock",
    )

    private fun groupName(gid: Int): String =
        GROUP_NAMES[gid]?.let { "$it($gid)" } ?: gid.toString()
}
