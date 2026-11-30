package frb.axeron.manager.ui.screen

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.outlined.FilterAlt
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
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
import frb.axeron.manager.ui.theme.capsuleContainerColor
import frb.axeron.manager.ui.theme.cardContainerColor
import frb.axeron.manager.ui.theme.statTileContainerColor
import frb.axeron.manager.ui.theme.statTileContentColor
import frb.axeron.manager.ui.util.LocalCapsuleInset
import frb.axeron.manager.ui.util.ProcDetail
import frb.axeron.manager.ui.util.ProcKind
import frb.axeron.manager.ui.viewmodel.ProcFilter
import frb.axeron.manager.ui.viewmodel.ProcInfo
import frb.axeron.manager.ui.viewmodel.ProcSort
import frb.axeron.manager.ui.viewmodel.ProcessManagerViewModel
import kotlinx.coroutines.launch
import java.util.Locale

private val IconSize = 40.dp
private val IconGap = 12.dp
private val ListPadding = 16.dp
private val ResWidth = 68.dp
private val CpuWidth = 68.dp
private val PillHeight = 40.dp
private val PillGap = 12.dp
private val CapsulePadding = 6.dp
private val CapsuleShadow = 10.dp
private val ControlsHeight = PillHeight + CapsulePadding * 2
private val InfoLabelWidth = 100.dp
private val DialogMaxWidth = 400.dp
private val ButtonPadding = PaddingValues(horizontal = 8.dp)
private const val CapsuleDimAlpha = 0.85f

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

    val capsuleInset = LocalCapsuleInset.current
    val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0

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
                    modifier = Modifier.padding(horizontal = ListPadding, vertical = 4.dp)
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
                    else -> LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            bottom = capsuleInset + PillGap + ControlsHeight + PillGap
                        )
                    ) {
                        items(shown, key = { it.pid }) { proc ->
                            ProcessRow(proc, query = vm.query, onClick = { vm.select(proc.pid) })
                        }
                    }
                }

                FloatingVisibility(
                    visible = vm.available && !imeVisible,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = capsuleInset + PillGap)
                ) {
                    ProcControlCapsule(
                        sort = vm.sort,
                        onSort = { vm.sort = it },
                        filter = vm.filter,
                        onFilter = { vm.filter = it },
                    )
                }
            }
        }
    }

    if (selected != null) {
        ProcessDialog(
            proc = selected,
            detail = vm.detail?.takeIf { it.pid == selected.pid },
            pssFallbackKb = vm.pssFallbackKb,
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

/**
 * AnimatedVisibility dipanggil lewat helper top-level agar tidak ikut me-resolve
 * ColumnScope.AnimatedVisibility dari Column di luar Box (DslMarker -> compile error).
 */
@Composable
private fun FloatingVisibility(
    visible: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = fadeIn() + slideInVertically(initialOffsetY = { it }),
        exit = fadeOut() + slideOutVertically(targetOffsetY = { it })
    ) {
        content()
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
            .padding(
                start = ListPadding + IconSize + IconGap,
                end = ListPadding,
                top = 4.dp,
                bottom = 6.dp
            ),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = stringResource(R.string.pm_col_process),
            style = style,
            color = color,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f)
        )
        Text("RES", style = style, color = color, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.End, modifier = Modifier.width(ResWidth))
        Text("CPU%", style = style, color = color, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.End, modifier = Modifier.width(CpuWidth))
    }
}

@Composable
private fun ProcessRow(proc: ProcInfo, query: String, onClick: () -> Unit) {
    val highlight = MaterialTheme.colorScheme.primary
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = ListPadding, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ProcessIcon(proc, IconSize)
        Spacer(Modifier.width(IconGap))
        Column(Modifier.weight(1f)) {
            Text(
                text = highlighted(proc.name, query, highlight),
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = highlighted(rowSubtitle(proc), query, highlight),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            // The command line, on rows the search matched through it.
            if (proc.cmdline != null) {
                Text(
                    text = highlighted(proc.cmdline, query, highlight),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Text(
            text = formatBytes(proc.rssBytes),
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.End,
            maxLines = 1,
            modifier = Modifier.width(ResWidth)
        )
        Text(
            text = formatCpu(proc.cpu),
            style = MaterialTheme.typography.bodyMedium,
            color = if (proc.cpu >= 30f) MaterialTheme.colorScheme.error
            else MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.End,
            maxLines = 1,
            modifier = Modifier.width(CpuWidth)
        )
    }
}

/** [text] with every occurrence of [query] (ignoring case) in the [color] of the search. */
private fun highlighted(text: String, query: String, color: Color) = buildAnnotatedString {
    append(text)
    val q = query.trim()
    if (q.isEmpty()) return@buildAnnotatedString
    var from = 0
    while (true) {
        val at = text.indexOf(q, from, ignoreCase = true)
        if (at < 0) break
        addStyle(SpanStyle(color = color), at, at + q.length)
        from = at + q.length
    }
}

private fun rowSubtitle(proc: ProcInfo): String = buildString {
    append("PID ").append(proc.pid)
    if (proc.kind == ProcKind.APP) {
        if (proc.userId != 0) append(" · User ").append(proc.userId)
        append(" · ").append(proc.processName)
    } else {
        append(" · ").append(proc.owner)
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

/**
 * Sort and filter as one floating capsule, built like the nav capsule under it (same body
 * colour, shadow and fade) with a selected-style pill per choice. It floats over the list, so
 * nothing sits behind it.
 */
@Composable
private fun ProcControlCapsule(
    sort: ProcSort,
    onSort: (ProcSort) -> Unit,
    filter: ProcFilter,
    onFilter: (ProcFilter) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = CircleShape,
        color = capsuleContainerColor().copy(alpha = CapsuleDimAlpha),
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        shadowElevation = CapsuleShadow
    ) {
        Row(
            modifier = Modifier.padding(CapsulePadding),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ProcPillMenu(
                icon = Icons.Filled.FilterList,
                options = ProcSort.entries.map { sortLabel(it) },
                selectedIndex = ProcSort.entries.indexOf(sort),
                onSelect = { onSort(ProcSort.entries[it]) }
            )
            ProcPillMenu(
                icon = Icons.Outlined.FilterAlt,
                options = ProcFilter.entries.map { filterLabel(it) },
                selectedIndex = ProcFilter.entries.indexOf(filter),
                onSelect = { onFilter(ProcFilter.entries[it]) }
            )
        }
    }
}

@Composable
private fun ProcPillMenu(
    icon: ImageVector,
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val onPill = MaterialTheme.colorScheme.onSecondaryContainer
    val primary = MaterialTheme.colorScheme.primary

    Box {
        Row(
            modifier = Modifier
                .height(PillHeight)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.secondaryContainer)
                .clickable { open = true }
                .padding(start = 14.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(icon, null, tint = onPill, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(
                text = options.getOrNull(selectedIndex).orEmpty(),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = onPill,
                maxLines = 1
            )
            Icon(Icons.Filled.ExpandMore, null, tint = onPill, modifier = Modifier.size(18.dp))
        }
        DropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            shape = RoundedCornerShape(24.dp),
            containerColor = cardContainerColor(),
            tonalElevation = 0.dp
        ) {
            options.forEachIndexed { index, label ->
                val isSelected = index == selectedIndex
                DropdownMenuItem(
                    modifier = Modifier
                        .padding(horizontal = 8.dp)
                        .clip(RoundedCornerShape(16.dp)),
                    text = {
                        Text(
                            text = label,
                            color = if (isSelected) primary else Color.Unspecified
                        )
                    },
                    trailingIcon = {
                        if (isSelected) Icon(Icons.Filled.Check, null, tint = primary)
                    },
                    onClick = { onSelect(index); open = false }
                )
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
    pssFallbackKb: Long?,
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

    var expanded by remember(proc.pid) { mutableStateOf(false) }
    var confirmForce by remember { mutableStateOf<Boolean?>(null) }
    val canKill = proc.pid > 1 && proc.kind != ProcKind.KERNEL

    val pssKb = detail?.pssKb ?: pssFallbackKb
    val pssText = when {
        pssKb != null -> kbText(pssKb)
        detail == null -> "…"
        else -> "—"
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = cardContainerColor(),
            modifier = Modifier
                .padding(horizontal = 16.dp)
                .widthIn(max = DialogMaxWidth)
                .fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ProcessIcon(proc, IconSize)
                    Spacer(Modifier.width(IconGap))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = proc.name,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "PID ${proc.pid} · PPID ${proc.ppid}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                    }
                }
                Spacer(Modifier.height(16.dp))

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ProcMetricTile(
                        label = if (samples > 0) "CPU AVG" else "CPU",
                        value = formatCpu(cpuShown),
                        modifier = Modifier.weight(1f)
                    )
                    ProcMetricTile("PSS", pssText, Modifier.weight(1f))
                    ProcMetricTile(
                        label = "RES",
                        value = formatBytes(detail?.rssKb?.times(1024) ?: proc.rssBytes),
                        modifier = Modifier.weight(1f)
                    )
                    ProcMetricTile(
                        label = "Threads",
                        value = (detail?.threads ?: proc.threads).toString(),
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(Modifier.height(8.dp))

                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState())
                ) {
                    SelectionContainer {
                        Column {
                            ProcInfoRow("User", "${proc.owner} (${proc.uid})")
                            ProcInfoRow("State", stateText(detail?.state?.firstOrNull() ?: proc.state))
                            ProcInfoRow("Command", detail?.exe?.ifBlank { null } ?: proc.processName)
                            if (expanded) {
                                ProcInfoRow("SHR", kbText(detail?.shrKb))
                                ProcInfoRow("SWAP", kbText(detail?.swapKb))
                                ProcInfoRow("Cmdline", detail?.cmdline?.ifBlank { null } ?: proc.processName)
                                if (detail != null) {
                                    ProcInfoRow("oom_adj", detail.oomAdj)
                                    ProcInfoRow("oom_score_adj", detail.oomScoreAdj)
                                    ProcInfoRow("Groups", detail.groups)
                                    ProcInfoRow("cpuset", detail.cpuset)
                                    ProcInfoRow("cgroup", detail.cgroup)
                                    ProcInfoRow("cpus", detail.cpus)
                                }
                            }
                        }
                    }
                }

                ProcMoreToggle(expanded = expanded, onToggle = { expanded = !expanded })

                if (recording) {
                    Text(
                        text = stringResource(R.string.pm_recording_samples, samples),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(bottom = 6.dp)
                    )
                }
                Spacer(Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilledTonalButton(
                        onClick = {
                            if (recording) {
                                recording = false
                            } else {
                                samples = 0
                                cpuSum = 0.0
                                recording = true
                            }
                        },
                        modifier = Modifier.weight(1f),
                        contentPadding = ButtonPadding
                    ) {
                        Text(
                            text = stringResource(
                                if (recording) R.string.pm_stop_recording else R.string.pm_record
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (canKill) {
                        OutlinedButton(
                            onClick = { confirmForce = false },
                            modifier = Modifier.weight(1f),
                            contentPadding = ButtonPadding
                        ) {
                            Text(
                                text = stringResource(R.string.pm_terminate),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        OutlinedButton(
                            onClick = { confirmForce = true },
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = MaterialTheme.colorScheme.error
                            ),
                            contentPadding = ButtonPadding
                        ) {
                            Text(
                                text = stringResource(R.string.pm_force_kill),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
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
private fun ProcMetricTile(label: String, value: String, modifier: Modifier = Modifier) {
    val content = statTileContentColor()
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(statTileContainerColor())
            .padding(horizontal = 6.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = content.copy(alpha = 0.75f),
            maxLines = 1
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = content,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun ProcInfoRow(label: String, value: String) {
    if (value.isBlank()) return
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.Top
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(InfoLabelWidth)
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun ProcMoreToggle(expanded: Boolean, onToggle: () -> Unit) {
    val primary = MaterialTheme.colorScheme.primary
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onToggle)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = stringResource(R.string.pm_more_details),
            style = MaterialTheme.typography.labelLarge,
            color = primary,
            modifier = Modifier.weight(1f)
        )
        Icon(
            imageVector = if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
            contentDescription = null,
            tint = primary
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
