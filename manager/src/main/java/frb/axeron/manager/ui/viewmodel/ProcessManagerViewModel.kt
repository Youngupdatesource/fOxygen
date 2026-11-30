package frb.axeron.manager.ui.viewmodel

import android.app.Application
import android.content.pm.PackageInfo
import android.os.SystemClock
import android.system.Os
import android.system.OsConstants
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import frb.axeron.manager.ui.util.ProcDetail
import frb.axeron.manager.ui.util.ProcKind
import frb.axeron.manager.ui.util.ProcessReader
import frb.axeron.manager.ui.util.RawProc
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** A process as the list shows it. */
data class ProcInfo(
    val pid: Int,
    val ppid: Int,
    /** What the row is called: the executable's name, or an app's label. */
    val name: String,
    /** argv[0] as the process set it (an app's package, `pkg:service`, a path...). */
    val processName: String,
    val uid: Int,
    val owner: String,
    val kind: ProcKind,
    val state: Char,
    val rssBytes: Long,
    /** Share of one core, as `top` shows it (so it can pass 100 on a multi-core device). */
    val cpu: Float,
    val threads: Int,
    val packageInfo: PackageInfo?,
    val userId: Int,
    val startTicks: Long = 0L,
    /** Full command line; only set on a search result that matched through it. */
    val cmdline: String? = null,
)

enum class ProcSort { CPU, MEMORY, PID, NAME }

enum class ProcFilter { ALL, APPS, SYSTEM, KERNEL, SHELL, ROOT }

class ProcessManagerViewModel(application: Application) : AndroidViewModel(application) {

    private val pm = application.packageManager
    private val pageSize = runCatching { Os.sysconf(OsConstants._SC_PAGESIZE) }.getOrDefault(4096L)
    private val clockTick = runCatching { Os.sysconf(OsConstants._SC_CLK_TCK) }
        .getOrDefault(100L).coerceAtLeast(1L)

    init {
        val helper = File(application.applicationInfo.nativeLibraryDir, "libaxps.so")
        ProcessReader.useHelper(if (helper.exists()) helper.path else null)
    }

    var processes by mutableStateOf<List<ProcInfo>>(emptyList())
        private set

    /** False once the server could not be asked. */
    var available by mutableStateOf(true)
        private set

    var loaded by mutableStateOf(false)
        private set

    var detail by mutableStateOf<ProcDetail?>(null)
        private set

    /** PSS in kB from dumpsys, asked only when /proc could not give it; null while unknown. */
    var pssFallbackKb by mutableStateOf<Long?>(null)
        private set

    /** Counts finished samples; the recording in the detail dialog takes one value per count. */
    var sampleCount by mutableStateOf(0)
        private set

    var memoryUsed by mutableStateOf(0L)
        private set
    var memoryTotal by mutableStateOf(0L)
        private set

    var sort by mutableStateOf(ProcSort.CPU)
    var filter by mutableStateOf(ProcFilter.ALL)
    private var queryState by mutableStateOf("")

    /** Search text: a level (Shell, Root...) or any text of a name or command line. */
    var query: String
        get() = queryState
        set(value) {
            queryState = value
            if (value.isNotBlank()) ensureCmdlines()
        }

    /** The process whose detail dialog is open (-1 = none). */
    var selectedPid by mutableStateOf(-1)
        private set

    private var pollJob: Job? = null
    private var pssFallbackJob: Job? = null
    private var pssFallbackPid = -1
    private var pssFallbackAt = 0L

    // (pid, start time) -> argv[0]; a pid that is reused has another start time.
    private val argvCache = HashMap<Long, String>()
    private val appCache = HashMap<String, Pair<PackageInfo, String>?>()

    // (pid, start time) -> full command line, read once a search is open.
    private val cmdlineCache = ConcurrentHashMap<Long, String>()
    private var cmdlineJob: Job? = null

    /** Bumped when [cmdlineCache] gained entries, so the search result is recomputed. */
    var cmdlineVersion by mutableIntStateOf(0)
        private set

    private var lastTicks = HashMap<Int, Long>()
    private var lastStart = HashMap<Int, Long>()
    private var lastNanos = 0L

    // The poll loop, a manual refresh and a kill's refresh must not interleave: the CPU deltas
    // and caches above belong to one sample at a time.
    private val sampling = Mutex()

    fun startPolling() {
        if (pollJob?.isActive == true) return
        pollJob = viewModelScope.launch(Dispatchers.IO) {
            var first = true
            while (isActive) {
                refreshOnce()
                // The first sample has no earlier one to measure CPU against: take the next soon.
                delay(if (first) FIRST_GAP_MS else POLL_MS)
                first = false
            }
        }
    }

    fun stopPolling() {
        pollJob?.cancel()
        pollJob = null
    }

    fun refreshNow() {
        viewModelScope.launch(Dispatchers.IO) { refreshOnce() }
    }

    fun select(pid: Int) {
        selectedPid = pid
        detail = null
        resetPssFallback()
        if (pid > 0) viewModelScope.launch(Dispatchers.IO) { refreshDetail() }
    }

    fun deselect() {
        selectedPid = -1
        detail = null
        resetPssFallback()
    }

    suspend fun kill(pid: Int, force: Boolean): Boolean = withContext(Dispatchers.IO) {
        val ok = ProcessReader.kill(pid, if (force) "KILL" else "TERM")
        delay(300)
        refreshOnce()
        ok
    }

    private suspend fun refreshDetail() {
        val pid = selectedPid
        if (pid <= 0) return
        val d = ProcessReader.detail(pid, pageSize)
        // The dialog may have been closed or moved on to another process meanwhile.
        if (selectedPid != pid) return
        detail = d
        if (d != null && d.pssKb == null) requestPssFallback(pid)
    }

    @Synchronized
    private fun requestPssFallback(pid: Int) {
        if (pssFallbackJob?.isActive == true) return
        val now = SystemClock.elapsedRealtime()
        if (pssFallbackPid == pid && now - pssFallbackAt < PSS_FALLBACK_MS) return
        pssFallbackPid = pid
        pssFallbackAt = now
        pssFallbackJob = viewModelScope.launch(Dispatchers.IO) {
            val kb = ProcessReader.pssFromDumpsys(pid)
            if (selectedPid == pid) pssFallbackKb = kb
        }
    }

    @Synchronized
    private fun resetPssFallback() {
        pssFallbackJob?.cancel()
        pssFallbackJob = null
        pssFallbackPid = -1
        pssFallbackAt = 0L
        pssFallbackKb = null
    }

    private suspend fun refreshOnce() = sampling.withLock { sample() }

    private suspend fun sample() {
        val snapshot = ProcessReader.snapshot()
        if (snapshot == null) {
            withContext(Dispatchers.Main) { available = false; loaded = true }
            return
        }
        val raws = snapshot.procs
        val now = snapshot.takenAtNanos
        val seconds = if (lastNanos == 0L) 0.0 else (now - lastNanos) / 1e9
        val firstSample = lastNanos == 0L

        // Names of the processes not seen before.
        val missing = raws.filter {
            it.argv0 == null && it.ppid != 2 && it.pid != 2 && !argvCache.containsKey(key(it))
        }.map { it.pid }
        if (missing.isNotEmpty()) {
            val names = ProcessReader.argv0(missing)
            for (raw in raws) {
                if (raw.pid in names) argvCache[key(raw)] = names.getValue(raw.pid)
            }
        }

        val nextTicks = HashMap<Int, Long>(raws.size)
        val nextStart = HashMap<Int, Long>(raws.size)
        val list = ArrayList<ProcInfo>(raws.size)
        for (raw in raws) {
            nextTicks[raw.pid] = raw.ticks
            nextStart[raw.pid] = raw.startTicks

            val cpu = if (firstSample || seconds <= 0.0 || lastStart[raw.pid] != raw.startTicks) 0f
            else {
                val delta = raw.ticks - (lastTicks[raw.pid] ?: raw.ticks)
                (delta / (seconds * clockTick) * 100.0).toFloat().coerceAtLeast(0f)
            }

            val argv0 = raw.argv0 ?: argvCache[key(raw)].orEmpty()
            val app = appFor(argv0)
            val name = when {
                app != null -> app.second
                argv0.isBlank() -> raw.comm
                argv0.startsWith("/") -> argv0.substringAfterLast('/').ifBlank { raw.comm }
                else -> argv0
            }
            list.add(
                ProcInfo(
                    pid = raw.pid,
                    ppid = raw.ppid,
                    name = name,
                    processName = argv0.ifBlank { raw.comm },
                    uid = raw.uid,
                    owner = ProcessReader.ownerName(raw.uid),
                    kind = ProcessReader.classify(raw, name, app != null),
                    state = raw.state,
                    rssBytes = raw.rssPages * pageSize,
                    cpu = cpu,
                    threads = raw.threads,
                    packageInfo = app?.first,
                    userId = if (raw.uid >= 0) raw.uid / 100000 else 0,
                    startTicks = raw.startTicks,
                )
            )
        }
        lastTicks = nextTicks
        lastStart = nextStart
        lastNanos = now
        // Forget names of processes that are gone.
        if (argvCache.size > raws.size * 2) {
            val live = raws.map { key(it) }.toHashSet()
            argvCache.keys.retainAll(live)
        }
        if (cmdlineCache.size > raws.size * 2) {
            val live = raws.map { key(it) }.toHashSet()
            cmdlineCache.keys.retainAll(live)
        }

        val (used, total) = readMemory()
        withContext(Dispatchers.Main) {
            processes = list
            available = true
            loaded = true
            memoryUsed = used
            memoryTotal = total
            sampleCount++
        }
        // New processes need their command line too while a search is open.
        if (query.isNotBlank()) ensureCmdlines()
        if (selectedPid > 0) refreshDetail()
    }

    /**
     * Reads the full command line of every process not read yet, a chunk at a time; the search
     * shows what it finds as it goes. Cached by (pid, start time), so each process is read once.
     */
    @Synchronized
    private fun ensureCmdlines() {
        if (cmdlineJob?.isActive == true) return
        val todo = processes.filter {
            it.kind != ProcKind.KERNEL && !cmdlineCache.containsKey(key(it.pid, it.startTicks))
        }
        if (todo.isEmpty()) return
        cmdlineJob = viewModelScope.launch(Dispatchers.IO) {
            for (chunk in todo.chunked(100)) {
                val got = ProcessReader.cmdlines(chunk.map { it.pid })
                for (p in chunk) cmdlineCache[key(p.pid, p.startTicks)] = got[p.pid].orEmpty()
                withContext(Dispatchers.Main) { cmdlineVersion++ }
            }
        }
    }

    private fun key(raw: RawProc): Long = key(raw.pid, raw.startTicks)

    private fun key(pid: Int, startTicks: Long): Long = (pid.toLong() shl 32) xor startTicks

    /** The installed app that [argv0] (`pkg` or `pkg:service`) belongs to, with its label. */
    private fun appFor(argv0: String): Pair<PackageInfo, String>? {
        val pkg = argv0.substringBefore(':')
        if (!PACKAGE_NAME.matches(pkg)) return null
        // Misses are cached too: most dotted names (HAL services) are not packages.
        if (appCache.containsKey(pkg)) return appCache[pkg]
        val found = try {
            val info = pm.getPackageInfo(pkg, 0)
            info to (info.applicationInfo?.loadLabel(pm)?.toString() ?: pkg)
        } catch (_: Exception) {
            null
        }
        appCache[pkg] = found
        return found
    }

    /** Used and total RAM in bytes, from /proc/meminfo (readable by any app). */
    private fun readMemory(): Pair<Long, Long> = try {
        var total = 0L
        var available = 0L
        File("/proc/meminfo").useLines { lines ->
            for (line in lines) {
                when {
                    line.startsWith("MemTotal:") -> total = kb(line)
                    line.startsWith("MemAvailable:") -> available = kb(line)
                }
                if (total > 0 && available > 0) break
            }
        }
        (total - available).coerceAtLeast(0L) to total
    } catch (e: Exception) {
        Log.w(TAG, "meminfo: ${e.message}")
        0L to 0L
    }

    private fun kb(line: String): Long =
        line.substringAfter(':').trim().substringBefore(' ').toLongOrNull()?.times(1024) ?: 0L

    // ---------------------------------------------------------------------------------------

    /**
     * [processes] filtered, searched and sorted as chosen. The search text matches a name, a
     * command line or a pid; and when it is a level (`Shell`, `Root`, `App`, `System`, `Kernel`)
     * every process of that level too.
     */
    fun visible(): List<ProcInfo> {
        cmdlineVersion // read: the result changes when more command lines were loaded
        val q = query.trim()
        val level = LEVEL_WORDS[q.lowercase()]
        val filtered = ArrayList<ProcInfo>()
        for (p in processes) {
            val kindOk = when (filter) {
                ProcFilter.ALL -> true
                ProcFilter.APPS -> p.kind == ProcKind.APP
                ProcFilter.SYSTEM -> p.kind == ProcKind.NATIVE
                ProcFilter.KERNEL -> p.kind == ProcKind.KERNEL
                ProcFilter.SHELL -> p.kind == ProcKind.SHELL
                ProcFilter.ROOT -> p.kind == ProcKind.SU
            }
            if (!kindOk) continue
            if (q.isEmpty()) {
                filtered.add(p)
                continue
            }
            val cmd = cmdlineCache[key(p.pid, p.startTicks)]
            val inCmd = !cmd.isNullOrEmpty() && cmd.contains(q, ignoreCase = true)
            val matches = (level != null && p.kind == level) ||
                    inCmd ||
                    p.name.contains(q, ignoreCase = true) ||
                    p.processName.contains(q, ignoreCase = true) ||
                    p.pid.toString() == q
            if (!matches) continue
            // The command line is shown on rows the search matched through it.
            filtered.add(if (inCmd && cmd != p.processName) p.copy(cmdline = cmd) else p)
        }
        return when (sort) {
            ProcSort.CPU -> filtered.sortedWith(compareByDescending<ProcInfo> { it.cpu }.thenByDescending { it.rssBytes })
            ProcSort.MEMORY -> filtered.sortedByDescending { it.rssBytes }
            ProcSort.PID -> filtered.sortedBy { it.pid }
            ProcSort.NAME -> filtered.sortedBy { it.name.lowercase() }
        }
    }

    override fun onCleared() {
        stopPolling()
        super.onCleared()
    }

    private companion object {
        const val TAG = "ProcessManagerVM"
        const val POLL_MS = 2000L
        const val FIRST_GAP_MS = 700L
        const val PSS_FALLBACK_MS = 8000L
        val LEVEL_WORDS = mapOf(
            "shell" to ProcKind.SHELL,
            "root" to ProcKind.SU,
            "su" to ProcKind.SU,
            "app" to ProcKind.APP,
            "apps" to ProcKind.APP,
            "system" to ProcKind.NATIVE,
            "native" to ProcKind.NATIVE,
            "kernel" to ProcKind.KERNEL,
        )
        val PACKAGE_NAME = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+$")
    }
}
