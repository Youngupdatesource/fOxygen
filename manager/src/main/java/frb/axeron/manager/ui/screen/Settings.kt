package frb.axeron.manager.ui.screen

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Adb
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Coffee
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FolderDelete
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.rememberLifecycleOwner
import com.ramcosta.composedestinations.annotation.Destination
import com.ramcosta.composedestinations.annotation.RootGraph
import com.ramcosta.composedestinations.generated.destinations.AppearanceScreenDestination
import com.ramcosta.composedestinations.generated.destinations.DeveloperScreenDestination
import com.ramcosta.composedestinations.generated.destinations.FlashScreenDestination
import com.ramcosta.composedestinations.generated.destinations.ProcessManagerScreenDestination
import com.ramcosta.composedestinations.generated.destinations.SettingsEditorScreenDestination
import com.ramcosta.composedestinations.navigation.DestinationsNavigator
import frb.axeron.manager.ui.navigation.navigateOnce
import frb.axeron.manager.ui.component.riseIn
import frb.axeron.manager.ui.util.LocalTabScrollStates
import frb.axeron.manager.ui.util.LocalCapsuleInset
import frb.axeron.adb.util.AdbEnvironment
import frb.axeron.api.Axeron
import frb.axeron.manager.R
import frb.axeron.manager.data.SettingsAccess
import frb.axeron.manager.ui.theme.axScrollTopAppBarColors
import frb.axeron.manager.ui.theme.cardContainerColor
import frb.axeron.manager.ui.theme.insetTextFieldColors
import frb.axeron.manager.ui.component.ConfirmResult
import frb.axeron.manager.ui.component.SettingsItem
import frb.axeron.manager.ui.component.SettingsItemType
import frb.axeron.manager.ui.component.rememberConfirmDialog
import frb.axeron.manager.ui.viewmodel.ViewModelGlobal
import frb.axeron.shared.AxeronApiConstant
import frb.axeron.shared.PathHelper
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Destination<RootGraph>
@Composable
fun SettingsScreen(navigator: DestinationsNavigator, viewModelGlobal: ViewModelGlobal) {
    val activateViewModel = viewModelGlobal.activateViewModel
    val settings = viewModelGlobal.settingsViewModel
//    val privilegeViewModel = viewModelGlobal.privilegeViewModel
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior(LocalTabScrollStates.current?.settingsBar ?: rememberTopAppBarState())
    val confirmDialog = rememberConfirmDialog()
    val scope = rememberCoroutineScope()

    var showDevDialog by remember { mutableStateOf(false) }

    DeveloperInfo(
        showDevDialog
    ) {
        showDevDialog = false
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.settings),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                },
                actions = {
                    IconButton(
                        modifier = Modifier.padding(end = 5.dp),
                        onClick = {
                            showDevDialog = true
                        })
                    {
                        Icon(Icons.Outlined.Info, null)
                    }
                },
                colors = axScrollTopAppBarColors(),
                scrollBehavior = scrollBehavior
            )
        }
    ) { paddingValues ->

        val axeronRunning = activateViewModel.axeronInfo.isRunning()

        Column(
            modifier = Modifier
                .padding(paddingValues)
                .nestedScroll(scrollBehavior.nestedScrollConnection)
                .verticalScroll(LocalTabScrollStates.current?.settings ?: rememberScrollState())
                .padding(top = 16.dp, bottom = LocalCapsuleInset.current + 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {

            // Each child rises in on the app's entrance (riseIn), like on Home. SettingsItem has
            // no modifier, so it sits in a Box (one child: the layout does not change);
            // AnimatedVisibility takes riseIn as its own modifier.
            AnimatedVisibility(visible = axeronRunning, modifier = Modifier.riseIn(0)) {
                val lifecycleOwner = rememberLifecycleOwner()
                DisposableEffect(Unit) {
                    val observer = object : androidx.lifecycle.DefaultLifecycleObserver {
                        override fun onResume(owner: androidx.lifecycle.LifecycleOwner) {
                            activateViewModel.checkShizukuIntercept()
                        }
                    }
                    lifecycleOwner.lifecycle.addObserver(observer)
                    onDispose {
                        lifecycleOwner.lifecycle.removeObserver(observer)
                    }
                }
                SettingsItem(
                    iconPainter = painterResource(R.drawable.ic_axeron),
                    label = stringResource(R.string.axeron_permission),
                    description = stringResource(R.string.axeron_permission_desc),
                    checked = activateViewModel.isShizukuActive,
                    onSwitchChange = {
                        activateViewModel.setShizukuIntercept(it)
                    }
                )
            }

            Box(Modifier.riseIn(1)) {
            SettingsItem(
                iconVector = Icons.Filled.Adb,
                label = stringResource(R.string.tcp_mode),
                description = stringResource(R.string.tcp_mode_desc),
                checked = settings.isTcpModeEnabled,
                onSwitchChange = {
                    settings.setTcpMode(it)
                }
            ) { enabled, checked ->
                // Inside the riseIn Box the nearest scope is BoxScope: the Column's is named.
                this@Column.AnimatedVisibility(checked) {
                    SettingsItem(
                        type = SettingsItemType.CHILD
                    ) { _, _ ->
                        var tcpPortText by remember {
                            mutableStateOf(settings.tcpPortInt.toString())
                        }
                        val context = LocalContext.current

                        Column(
                            modifier = Modifier.padding(horizontal = 12.dp)
                        ) {
                            var isFocused by remember { mutableStateOf(false) }
                            val focusManager = LocalFocusManager.current

                            val portInt = tcpPortText.toIntOrNull()
                            val isError = tcpPortText.isNotEmpty() &&
                                    (portInt == null || portInt !in 1024..65535)

                            TextField(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .onFocusChanged { state ->
                                        isFocused = state.isFocused
                                    },
                                value = tcpPortText,
                                onValueChange = { newValue ->
                                    if (newValue.all { it.isDigit() } && newValue.length <= 5) {
                                        tcpPortText = newValue
                                    }
                                },
                                label = {
                                    Text(stringResource(R.string.tcp_port))
                                },
                                supportingText = {
                                    AnimatedVisibility(
                                        visible = isError,
                                        modifier = Modifier.padding(bottom = 6.dp)
                                    ) {
                                        Text(
                                            text = stringResource(R.string.invalid_port),
                                            color = MaterialTheme.colorScheme.error
                                        )
                                    }
                                },
                                isError = isError,
                                trailingIcon = {
                                    if (isFocused) {
                                        IconButton(
                                            enabled = !isError && portInt != null,
                                            onClick = {
                                                portInt?.let {
                                                    settings.setTcpPort(it)
                                                    focusManager.clearFocus()
                                                }
                                            }
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Save,
                                                contentDescription = "Save TCP port"
                                            )
                                        }
                                    } else if (settings.tcpPortInt != AdbEnvironment.getAdbTcpPort()) {
                                        val reactiveToChange = stringResource(R.string.reactive_to_apply)
                                        IconButton(
                                            onClick = {
                                                Toast.makeText(
                                                    context,
                                                    reactiveToChange,
                                                    Toast.LENGTH_SHORT
                                                ).show()
                                            }
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.RestartAlt,
                                                contentDescription = "Re-Activate fOxygen"
                                            )
                                        }
                                    }
                                },
                                colors = insetTextFieldColors(),
                                shape = RoundedCornerShape(12.dp),
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Number
                                ),
                                singleLine = true
                            )

                        }
                    }
                }
            }

            } // riseIn(1)

            Box(Modifier.riseIn(2)) {
            SettingsItem(
                iconVector = Icons.Filled.RestartAlt,
                label = stringResource(R.string.active_on_boot),
                description = stringResource(R.string.active_on_boot_desc),
                checked = settings.isActivateOnBootEnabled,
                onSwitchChange = {
                    settings.setActivateOnBoot(it)
                }
            )
            }

            Box(Modifier.riseIn(3)) {
            SettingsItem(
                iconVector = Icons.Filled.Refresh,
                label = stringResource(R.string.ignite_when_relog),
                description = stringResource(R.string.ignite_when_relog_desc),
                checked = settings.isIgniteWhenRelogEnabled,
                onSwitchChange = {
                    settings.setIgniteWhenRelog(it)
                }
            )
            }

            AnimatedVisibility(visible = axeronRunning, modifier = Modifier.riseIn(4)) {
                val title = stringResource(R.string.ask_reset_path)
                val content = stringResource(R.string.ask_reset_path_desc)
                val confirm = stringResource(R.string.reset)
                val dismiss = stringResource(R.string.cancel)
                SettingsItem(
                    iconVector = Icons.Filled.FolderDelete,
                    label = stringResource(R.string.reset_path),
                    description = stringResource(R.string.reset_path_desc),
                    onClick = {
                        scope.launch {
                            val confirmResult = confirmDialog.awaitConfirm(
                                title,
                                content = content.format(PathHelper.getWorkingPath(
                                    Axeron.getAxeronInfo().isRoot(),
                                    AxeronApiConstant.folder.PARENT
                                ).absolutePath),
                                confirm = confirm,
                                dismiss = dismiss
                            )
                            if (confirmResult == ConfirmResult.Confirmed) {
                                navigator.navigateOnce(FlashScreenDestination(FlashIt.FlashUninstall))
                            }
                        }
                    }
                )
            }

            Box(Modifier.riseIn(5)) {
            SettingsItem { _, _ ->
//                AnimatedVisibility(visible = axeronRunning) {
//                    SettingsItem(
//                        type = SettingsItemType.CHILD,
//                        iconVector = Icons.Filled.Apps,
//                        label = "AppList Manager",
//                        onClick = {
//                            navigator.navigate(AppsScreenDestination)
//                        }
//                    )
//                }

                val context = LocalContext.current
                val canEditSettings = axeronRunning ||
                    SettingsAccess.canWriteSecure(context) ||
                    SettingsAccess.canWriteSystem(context)
                this@Column.AnimatedVisibility(visible = canEditSettings) {
                    SettingsItem(
                        type = SettingsItemType.CHILD,
                        iconVector = Icons.Filled.Edit,
                        label = stringResource(R.string.settings_editor),
                        onClick = {
                            navigator.navigateOnce(SettingsEditorScreenDestination)
                        }
                    )
                }

                // Reads /proc through the Axeron server, so it needs the server running.
                this@Column.AnimatedVisibility(visible = axeronRunning) {
                    SettingsItem(
                        type = SettingsItemType.CHILD,
                        iconVector = Icons.Filled.Memory,
                        label = stringResource(R.string.process_manager),
                        onClick = {
                            navigator.navigateOnce(ProcessManagerScreenDestination)
                        }
                    )
                }

                SettingsItem(
                    type = SettingsItemType.CHILD,
                    iconVector = Icons.Filled.Palette,
                    label = stringResource(R.string.appearance),
                    onClick = {
                        navigator.navigateOnce(AppearanceScreenDestination)
                    }
                )

                SettingsItem(
                    type = SettingsItemType.CHILD,
                    iconVector = Icons.Filled.BugReport,
                    label = stringResource(R.string.developer),
                    onClick = {
                        navigator.navigateOnce(DeveloperScreenDestination)
                    }
                )

            }
            } // riseIn(5)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeveloperInfo(
    showDialog: Boolean,
    onDismissRequest: () -> Unit
) {
    val uriHandler = LocalUriHandler.current
    val githubUrl = "https://github.com/Youngupdatesource"
    val telegramUrl = "https://t.me/Youngupdatesource"
    val sociabuzzUrl = "https://sociabuzz.com/reljawa/tribe"

    if (showDialog) {
        ModalBottomSheet(
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = cardContainerColor(),
            onDismissRequest = onDismissRequest
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(110.dp)
                        .shadow(8.dp, CircleShape)
                        .clip(CircleShape)
                        .background(Color(0xFF303030)),
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.maintainer_avatar),
                        contentDescription = "Developer Profile Picture",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(CircleShape)
                            .background(Color(0xFF303030))
                    )
                }


                Spacer(modifier = Modifier.height(16.dp))

                Text(
                    text = "Youngupdatesource (RelJawa)",
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = stringResource(R.string.developer_and_maintainer),
                    fontSize = 15.sp,
                    color = MaterialTheme.colorScheme.primary
                )

                Spacer(modifier = Modifier.height(16.dp))

                Text(
                    text = "“Everything is an Idea”",
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.8f),
                    modifier = Modifier.padding(horizontal = 16.dp)
                )

                Spacer(modifier = Modifier.height(24.dp))

                Row(
                    modifier = Modifier
                        .padding(top = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    // Tombol GitHub
                    FilledTonalButton(
                        onClick = { uriHandler.openUri(githubUrl) },
                        modifier = Modifier.height(38.dp)
                    ) {
                        Icon(
                            painter = painterResource(id = R.drawable.ic_github),
                            contentDescription = "GitHub",
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.github))
                    }

                    // Tombol Telegram
                    FilledTonalButton(
                        onClick = { uriHandler.openUri(telegramUrl) },
                        modifier = Modifier.height(38.dp)
                    ) {
                        Icon(
                            painter = painterResource(id = R.drawable.ic_telegram),
                            contentDescription = "Telegram",
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.telegram))
                    }
                }
                Spacer(modifier = Modifier.height(16.dp))

                FilledTonalButton(
                    onClick = { uriHandler.openUri(sociabuzzUrl) },
                    modifier = Modifier.height(38.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Coffee,
                        contentDescription = "Support / Donate",
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.support_or_donate))
                }

                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }
}