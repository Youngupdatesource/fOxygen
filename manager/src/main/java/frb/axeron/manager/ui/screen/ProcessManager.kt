package frb.axeron.manager.ui.screen

import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropUp
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.dropUnlessResumed
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ramcosta.composedestinations.annotation.Destination
import com.ramcosta.composedestinations.annotation.RootGraph
import com.ramcosta.composedestinations.navigation.DestinationsNavigator
import frb.axeron.manager.R
import frb.axeron.manager.ui.component.AppIcon
import frb.axeron.manager.ui.component.SearchAppBar
import frb.axeron.manager.ui.theme.cardContainerColor
import frb.axeron.manager.ui.util.LocalCapsuleInset
import frb.axeron.manager.ui.util.ProcDetail
import frb.axeron.manager.ui.util.ProcKind
import frb.axeron.manager.ui.viewmodel.ProcFilter
import frb.axeron.manager.ui.viewmodel.ProcInfo
import frb.axeron.manager.ui.viewmodel.ProcSort
import frb.axeron.manager.ui.viewmodel.ProcessManagerViewModel
import kotlinx.coroutines.launch
import java.util.Locale

private val IconSize = 44.dp
private val ResWidth = 72.dp
private val CpuWidth = 68.dp

@OptIn(ExperimentalMaterial3Api::class)
@Destination<RootGraph>
@Composable
fun ProcessManagerScreen(navigator: DestinationsNavigator) {
    val vm: ProcessManagerViewModel = viewModel()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // Polls only while the screen is on top and visible.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> vm.startPolling()
                Lifecycle.Event.ON_STOP -> vm.stopPolling()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            vm.stopPolling()
        }
    }

    // Sorting hundreds of rows is done when the list or the choices change, not per frame.
    val shown by remember(vm) { derivedStateOf { vm.visible() } }

    val selected = vm.processes.firstOrNull { it.pid == vm.selectedPid }
    // A killed process leaves the list: close its dialog.
    LaunchedEffect(selected, vm.selectedPid) {
        if (vm.selectedPid > 0 && selected == null && vm.loaded) vm.deselect()
    }

    Scaffold(
        topBar = {
            SearchAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.process_manager),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                },
                searchLabel = stringResource(R.string.pm_search),
                searchText = vm.query,
                onSearchTextChange = { vm.query = it },
                onClearClick = { vm.query = "" },
                onBackClick = dropUnlessResumed { navigator.popBackStack() },
                action = {
                    IconButton(onClick = { vm.refreshNow() }) {
                        Icon(Icons.Outlined.Refresh, null)
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            if (vm.memoryTotal > 0) {
                Text(
                    text = stringResource(
                        R.string.pm_summary,
                        vm.processes.size,
                        formatBytes(vm.memoryUsed),
                        formatBytes(vm.memoryTotal)
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                )
            }

            ColumnHeader()

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                when {
                    !vm.available -> CenterHint(stringResource(R.string.pm_unavailable))
                    vm.loaded && shown.isEmpty() -> CenterHint(stringResource(R.string.pm_empty))
                    else -> LazyColumn(modifier = Modifier.fillMaxSize()) {
                        items(shown, key = { it.pid }) { proc ->
                            ProcessRow(proc, onClick = { vm.select(proc.pid) })
                        }
                    }
                }
            }

            BottomBar(
                sort = vm.sort,
                onSort = { vm.sort = it },
                filter = vm.filter,
                onFilter = { vm.filter = it },
            )
        }
    }

    if (selected != null) {
        ProcessDialog(
            proc = selected,
            detail = vm.detail?.takeIf { it.pid == selected.pid },
            sampleCount = vm.sampleCount,
            onDismiss = { vm.deselect() },
            onKill = { force ->
                scope.launch {
                    val ok = vm.kill(selected.pid, force)
                    Toast.makeText(
                        context,
                        context.getString(if (ok) R.string.pm_signal_sent else R.string.pm_signal_failed),
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        )
    }
}

@Composable
private fun CenterHint(text: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(32.dp)
        )
    }
}

@Composable
private fun ColumnHeader() {
    val style = MaterialTheme.typography.labelMedium
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp + IconSize + 12.dp, end = 16.dp, top = 4.dp, bottom = 4.dp)
    ) {
        Text("PID", style = style, color = color, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        Text("RES", style = style, color = color, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.End, modifier = Modifier.width(ResWidth))
        Text("CPU%", style = style, color = color, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.End, modifier = Modifier.width(CpuWidth))
    }
}

@Composable
private fun ProcessRow(proc: ProcInfo, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ProcessIcon(proc, IconSize)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = proc.name,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (proc.kind == ProcKind.APP) {
                Text(
                    text = "User ${proc.userId} · ${proc.processName}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = proc.pid.toString(),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = formatBytes(proc.rssBytes),
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.End,
                    modifier = Modifier.width(ResWidth)
                )
                Text(
                    text = formatCpu(proc.cpu),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (proc.cpu >= 30f) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.End,
                    modifier = Modifier.width(CpuWidth)
                )
            }
        }
    }
}

/**
 * Original Android / Linux processes get the penguin, apps their own icon. Anything started on
 * top of the system gets a terminal: shell level plain, root level with "Su" at its top-right.
 */
@Composable
private fun ProcessIcon(proc: ProcInfo, size: Dp) {
    when (proc.kind) {
        ProcKind.APP -> {
            val info = proc.packageInfo
            if (info != null) {
                AppIcon(
                    packageInfo = info,
                    contentDescription = proc.name,
                    modifier = Modifier.size(size)
                )
            } else {
                Image(painterResource(R.drawable.ic_tux), null, Modifier.size(size))
            }
        }

        ProcKind.NATIVE, ProcKind.KERNEL ->
            Image(painterResource(R.drawable.ic_tux), null, Modifier.size(size))

        ProcKind.SHELL, ProcKind.SU -> {
            Box(Modifier.size(size)) {
                Box(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(size - 4.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.secondaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Filled.Terminal,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.size(size * 0.6f)
                    )
                }
                if (proc.kind == ProcKind.SU) {
                    Text(
                        text = "Su",
                        color = MaterialTheme.colorScheme.onError,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .offset(x = 3.dp, y = (-2).dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(MaterialTheme.colorScheme.error)
                            .padding(horizontal = 4.dp, vertical = 1.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun BottomBar(
    sort: ProcSort,
    onSort: (ProcSort) -> Unit,
    filter: ProcFilter,
    onFilter: (ProcFilter) -> Unit,
) {
    Surface(color = cardContainerColor(), modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 4.dp)
                // The floating nav capsule sits over the bottom of the screen.
                .padding(bottom = LocalCapsuleInset.current),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            var sortOpen by remember { mutableStateOf(false) }
            var filterOpen by remember { mutableStateOf(false) }

            Box {
                TextButton(onClick = { sortOpen = true }) {
                    Text(sortLabel(sort))
                    Icon(Icons.Filled.ArrowDropUp, null)
                }
                DropdownMenu(expanded = sortOpen, onDismissRequest = { sortOpen = false }) {
                    ProcSort.entries.forEach { option ->
                        DropdownMenuItem(
                            text = { Text(sortLabel(option)) },
                            onClick = { onSort(option); sortOpen = false }
                        )
                    }
                }
            }

            Box {
                TextButton(onClick = { filterOpen = true }) {
                    Text(filterLabel(filter))
                    Icon(Icons.Filled.ArrowDropUp, null)
                }
                DropdownMenu(expanded = filterOpen, onDismissRequest = { filterOpen = false }) {
                    ProcFilter.entries.forEach { option ->
                        DropdownMenuItem(
                            text = { Text(filterLabel(option)) },
                            onClick = { onFilter(option); filterOpen = false }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun sortLabel(sort: ProcSort): String = stringResource(
    when (sort) {
        ProcSort.CPU -> R.string.pm_sort_cpu
        ProcSort.MEMORY -> R.string.pm_sort_memory
        ProcSort.PID -> R.string.pm_sort_pid
        ProcSort.NAME -> R.string.pm_sort_name
    }
)

@Composable
private fun filterLabel(filter: ProcFilter): String = stringResource(
    when (filter) {
        ProcFilter.ALL -> R.string.pm_filter_all
        ProcFilter.APPS -> R.string.pm_filter_apps
        ProcFilter.SYSTEM -> R.string.pm_filter_system
        ProcFilter.KERNEL -> R.string.pm_filter_kernel
        ProcFilter.SHELL -> R.string.pm_filter_shell
        ProcFilter.ROOT -> R.string.pm_filter_root
    }
)

// -------------------------------------------------------------------------------------------
// Detail dialog
// -------------------------------------------------------------------------------------------

@Composable
private fun ProcessDialog(
    proc: ProcInfo,
    detail: ProcDetail?,
    sampleCount: Int,
    onDismiss: () -> Unit,
    onKill: (force: Boolean) -> Unit,
) {
    // Recording: CPU(AVG) becomes the mean of the samples taken since "Start recording".
    var recording by remember(proc.pid) { mutableStateOf(false) }
    var samples by remember(proc.pid) { mutableIntStateOf(0) }
    var cpuSum by remember(proc.pid) { mutableStateOf(0.0) }
    LaunchedEffect(sampleCount, recording) {
        if (recording) {
            samples++
            cpuSum += proc.cpu
        }
    }
    val cpuShown = if (samples > 0) (cpuSum / samples).toFloat() else proc.cpu

    var confirmForce by remember { mutableStateOf<Boolean?>(null) }
    val canKill = proc.pid > 1 && proc.kind != ProcKind.KERNEL

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = cardContainerColor(),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ProcessIcon(proc, IconSize)
                    Spacer(Modifier.width(16.dp))
                    Text(
                        text = proc.name,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.height(16.dp))

                // Long-press selects and copies, as in a terminal.
                SelectionContainer {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        StatRow("Pid" to proc.pid.toString(), "PPid" to proc.ppid.toString(), "PSS" to kbText(detail?.pssKb))
                        StatRow("CPU(AVG)" to formatCpu(cpuShown), "Threads" to (detail?.threads ?: proc.threads).toString())
                        StatRow(
                            "RES" to formatBytes(detail?.rssKb?.times(1024) ?: proc.rssBytes),
                            "SHR" to kbText(detail?.shrKb),
                            "SWAP" to kbText(detail?.swapKb)
                        )
                        Spacer(Modifier.height(2.dp))
                        Field("App", proc.name)
                        Field("Command", detail?.exe?.ifBlank { null } ?: proc.processName)
                        Field("Cmdline", detail?.cmdline?.ifBlank { null } ?: proc.processName)
                        Field("User", "${proc.owner} (${proc.uid})")
                        Field("State", stateText(detail?.state?.firstOrNull() ?: proc.state))
                        if (detail != null) {
                            Field("Groups", detail.groups)
                            Field("cpuset", detail.cpuset)
                            Field("cgroup", detail.cgroup)
                            Field("cpus", detail.cpus)
                            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                                Field("oom_adj", detail.oomAdj, Modifier.weight(1f))
                                Field("oom_score_adj", detail.oomScoreAdj, Modifier.weight(1.4f))
                            }
                        }
                    }
                }

                Spacer(Modifier.height(16.dp))
                if (recording) {
                    Text(
                        text = stringResource(R.string.pm_recording_samples, samples),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(bottom = 6.dp)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    FilledTonalButton(
                        onClick = { samples = 0; cpuSum = 0.0; recording = true },
                        enabled = !recording
                    ) { Text(stringResource(R.string.pm_start_recording)) }
                    FilledTonalButton(
                        onClick = { recording = false },
                        enabled = recording
                    ) { Text(stringResource(R.string.pm_stop_recording)) }
                }
                if (canKill) {
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(onClick = { confirmForce = false }) {
                            Text(stringResource(R.string.pm_terminate))
                        }
                        OutlinedButton(
                            onClick = { confirmForce = true },
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = MaterialTheme.colorScheme.error
                            )
                        ) { Text(stringResource(R.string.pm_force_kill)) }
                    }
                }
            }
        }
    }

    confirmForce?.let { force ->
        val signal = if (force) "SIGKILL" else "SIGTERM"
        AlertDialog(
            onDismissRequest = { confirmForce = null },
            title = { Text(stringResource(R.string.pm_kill_title)) },
            text = {
                Column {
                    Text(stringResource(R.string.pm_kill_message, proc.name, proc.pid, signal))
                    if (proc.kind != ProcKind.APP && proc.kind != ProcKind.SHELL) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            stringResource(R.string.pm_kill_system_warning),
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            },
            confirmButton = {
                Button(onClick = { confirmForce = null; onKill(force) }) {
                    Text(stringResource(R.string.pm_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmForce = null }) {
                    Text(stringResource(R.string.pm_cancel))
                }
            }
        )
    }
}

@Composable
private fun StatRow(vararg pairs: Pair<String, String>) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        pairs.forEach { (label, value) ->
            Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = value,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun Field(label: String, value: String, modifier: Modifier = Modifier) {
    if (value.isBlank()) return
    Row(modifier = modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.width(if (label.length > 8) 88.dp else 76.dp)
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontFamily = FontFamily.Serif,
            modifier = Modifier.weight(1f)
        )
    }
}

// -------------------------------------------------------------------------------------------
// Formatting
// -------------------------------------------------------------------------------------------

private fun formatBytes(bytes: Long): String {
    val kb = bytes / 1024
    return when {
        kb < 1024 -> "${kb}KB"
        kb < 1024 * 1024 -> "${kb / 1024}MB"
        else -> String.format(Locale.US, "%.1fGB", kb / 1024.0 / 1024.0)
    }
}

private fun kbText(kb: Long?): String = if (kb == null) "—" else formatBytes(kb * 1024)

private fun formatCpu(cpu: Float): String = String.format(Locale.US, "%.2f%%", cpu)

private fun stateText(state: Char): String = when (state) {
    'R' -> "R (running)"
    'S' -> "S (sleeping)"
    'D' -> "D (disk sleep)"
    'Z' -> "Z (zombie)"
    'T' -> "T (stopped)"
    't' -> "t (tracing stop)"
    'X', 'x' -> "X (dead)"
    'I' -> "I (idle)"
    else -> state.toString()
}
