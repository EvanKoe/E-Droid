package app.edroid.ui.installer

import android.content.Context
import android.content.Intent
import android.text.format.Formatter
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.InstallMobile
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.edroid.R
import app.edroid.data.install.canOpenApp
import app.edroid.data.install.openApp
import app.edroid.data.install.shizuku.ShizukuStatus
import app.edroid.ui.components.FolderDownloadIcon
import app.edroid.ui.components.PageTitle
import app.edroid.ui.components.ScallopedBadgeIcon
import app.edroid.ui.theme.GroupedItemSpacing
import app.edroid.ui.theme.Layering
import app.edroid.ui.theme.groupedShapeAt

/** Log tag. */
private const val TAG = "ApkInstallerScreen"

/** Package name of the Shizuku app, whose launch intent "Open Shizuku" fires. */
private const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"

/** Where "Get Shizuku" leads. */
private const val SHIZUKU_URL = "https://shizuku.rikka.app/"

/** Mime types offered to the document picker; some file providers label APKs as plain binaries. */
private val ApkMimeTypes = arrayOf("application/vnd.android.package-archive", "application/octet-stream")

/** Converts a 0..1 install fraction to a percentage. */
private const val PERCENT = 100

/** How many cards the screen groups: the Shizuku status card and the picker card. */
private const val CARD_COUNT = 2

/** Extra room between the title and the Shizuku card on the empty screen. */
private val EmptySectionGap = 16.dp

/** Size of the folder illustration on the empty screen. */
private val EmptyIllustrationSize = 112.dp

/** Widest the empty screen's hint runs before wrapping. */
private val EmptyHintMaxWidth = 280.dp

/** Height of the wide Open files button. */
private val EmptyButtonHeight = 64.dp

/** Size of the verified badge when Shizuku is ready. */
private val ShizukuBadgeSize = 72.dp

/** Size of the check or cross drawn over the scalloped badge. */
private val ShizukuBadgeGlyphSize = 36.dp

/** Size of the info glyph for every other Shizuku state. */
private val ShizukuInfoSize = 32.dp

/**
 * Installs an APK picked from the device through Shizuku, which sidesteps the system installer's
 * block on some apps. Shows the Shizuku state first, then the picked file and its install progress.
 *
 * @param contentPadding insets handed down by `MainScreen` so content clears both scrims.
 */
@Composable
fun ApkInstallerScreen(
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
    viewModel: ApkInstallerViewModel = viewModel(factory = ApkInstallerViewModel.Factory),
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(viewModel::pick)
    }

    // Small confirmation once the picked file is deleted
    LaunchedEffect(Unit) {
        viewModel.fileDeleted.collect {
            Toast.makeText(context, R.string.apk_installer_file_deleted, Toast.LENGTH_SHORT).show()
        }
    }

    // Installing or starting Shizuku happens outside EDroid; look again whenever the screen comes back.
    LifecycleResumeEffect(Unit) {
        viewModel.refreshShizuku()
        onPauseOrDispose {}
    }

    val onChoose = {
        haptics.performHapticFeedback(HapticFeedbackType.VirtualKey)
        picker.launch(ApkMimeTypes)
    }

    val shizukuCard = @Composable { shape: Shape ->
        ShizukuCard(
            status = state.shizuku,
            shape = shape,
            onGrant = viewModel::requestPermission,
            onOpenShizuku = { context.launchShizuku() },
            onGetShizuku = { context.openShizukuPage() },
        )
    }

    // Nothing picked yet: an invitation to import a file, with the button pinned above the nav bar
    if (state.picked == null) {
        EmptyInstaller(
            phase = state.phase,
            contentPadding = contentPadding,
            shizukuCard = shizukuCard,
            onChoose = onChoose,
            modifier = modifier,
        )
        return
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(contentPadding),
        verticalArrangement = Arrangement.spacedBy(GroupedItemSpacing),
    ) {

        // Page title
        PageTitle(stringResource(R.string.apk_installer_title))

        // Shizuku status card
        shizukuCard(groupedShapeAt(0, CARD_COUNT))

        // Picker and picked APK card
        PickerCard(
            state = state,
            shape = groupedShapeAt(1, CARD_COUNT),
            onChoose = onChoose,
            onInstall = {
                haptics.performHapticFeedback(HapticFeedbackType.VirtualKey)
                viewModel.install()
            },
            onOpen = { packageName -> context.openApp(packageName) },
            onDeleteFile = {
                haptics.performHapticFeedback(HapticFeedbackType.VirtualKey)
                viewModel.deleteSource()
            },
        )
    }
}

/**
 * The screen before any APK is picked: title and Shizuku card on top, a folder illustration with a
 * hint in the middle (or the read progress / invalid-file error), and a wide Open files button at
 * the bottom, just above the nav bar.
 */
@Composable
private fun EmptyInstaller(
    phase: Phase,
    contentPadding: PaddingValues,
    shizukuCard: @Composable (Shape) -> Unit,
    onChoose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val reading = phase == Phase.Reading

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(contentPadding),
        verticalArrangement = Arrangement.spacedBy(GroupedItemSpacing),
    ) {

        // Page title
        PageTitle(stringResource(R.string.apk_installer_title))

        Spacer(Modifier.height(EmptySectionGap))

        // Shizuku status card
        shizukuCard(groupedShapeAt(0, 1))

        // Illustration and hint, centred in the space left
        Column(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(FolderDownloadIcon, contentDescription = null, tint = muted, modifier = Modifier.size(EmptyIllustrationSize))

            Spacer(Modifier.height(16.dp))

            Text(
                stringResource(R.string.apk_installer_empty_hint),
                style = MaterialTheme.typography.titleMedium,
                color = muted,
                textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(max = EmptyHintMaxWidth),
            )

            // Reading progress or the reason the last pick was refused
            if (reading) {
                Spacer(Modifier.height(16.dp))
                LinearProgressIndicator(modifier = Modifier.widthIn(max = EmptyHintMaxWidth).fillMaxWidth())
            } else if (phase == Phase.Invalid) {
                Spacer(Modifier.height(12.dp))
                ErrorText(stringResource(R.string.git_error_not_apk))
            }
        }

        // Open files button
        Button(
            onClick = onChoose,
            enabled = !reading,
            modifier = Modifier.fillMaxWidth().height(EmptyButtonHeight),
        ) {
            Text(stringResource(R.string.apk_installer_open_files), style = MaterialTheme.typography.titleMedium)
        }
    }
}

/**
 * Shizuku's state as a badge and a short line and, when something is left for the user to do, the
 * button that does it. Ready shows a verified badge on the primary container.
 */
@Composable
private fun ShizukuCard(
    status: ShizukuStatus,
    shape: Shape,
    onGrant: () -> Unit,
    onOpenShizuku: () -> Unit,
    onGetShizuku: () -> Unit,
) {
    @StringRes val message = when (status) {
        ShizukuStatus.NotInstalled -> R.string.shizuku_not_installed
        ShizukuStatus.NotRunning -> R.string.shizuku_not_running
        ShizukuStatus.Unsupported -> R.string.shizuku_unsupported
        ShizukuStatus.PermissionNeeded -> R.string.shizuku_permission_needed
        ShizukuStatus.PermissionDenied -> R.string.shizuku_permission_denied
        ShizukuStatus.Ready -> R.string.shizuku_ready
    }
    val ready = status == ShizukuStatus.Ready
    val noPermission = status == ShizukuStatus.PermissionNeeded || status == ShizukuStatus.PermissionDenied
    val scheme = MaterialTheme.colorScheme

    // Action button; the denied state has none because only the Shizuku app can lift it
    val action: Pair<Int, () -> Unit>? = when (status) {
        ShizukuStatus.PermissionNeeded -> R.string.shizuku_action_grant to onGrant
        ShizukuStatus.NotRunning -> R.string.shizuku_action_open to onOpenShizuku
        ShizukuStatus.NotInstalled, ShizukuStatus.Unsupported -> R.string.shizuku_action_get to onGetShizuku
        ShizukuStatus.PermissionDenied, ShizukuStatus.Ready -> null
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = shape,
        colors = when {
            ready -> CardDefaults.cardColors(containerColor = scheme.primaryContainer, contentColor = scheme.onPrimaryContainer)
            noPermission -> CardDefaults.cardColors(containerColor = scheme.errorContainer, contentColor = scheme.onErrorContainer)
            else -> CardDefaults.cardColors(containerColor = scheme.secondaryContainer, contentColor = scheme.onSecondaryContainer)
        },
    ) {
        Row(
            Modifier.padding(24.dp).animateContentSize(),
            horizontalArrangement = Arrangement.spacedBy(24.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {

            // Badge
            when {
                ready -> ShizukuBadge(Icons.Rounded.Check, badgeColor = scheme.primary, glyphColor = scheme.onPrimary)

                noPermission -> ShizukuBadge(Icons.Rounded.Close, badgeColor = scheme.error, glyphColor = scheme.onError)

                else -> Icon(Icons.Rounded.Info, contentDescription = null, modifier = Modifier.size(ShizukuInfoSize))
            }

            // Status text, with the action button under it
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    stringResource(message),
                    style = when {
                        ready -> MaterialTheme.typography.headlineSmall
                        noPermission -> MaterialTheme.typography.titleMedium
                        else -> MaterialTheme.typography.bodyLarge
                    },
                )

                action?.let { (label, onClick) ->
                    Button(
                        onClick = onClick,
                        colors = if (noPermission) {
                            ButtonDefaults.buttonColors(containerColor = scheme.onErrorContainer, contentColor = scheme.onError)
                        } else {
                            ButtonDefaults.filledTonalButtonColors()
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(stringResource(label)) }
                }
            }
        }
    }
}

/**
 * The Choose APK button, then the picked file's details with Install, progress, result and Open.
 */
@Composable
private fun PickerCard(
    state: ApkInstallerUiState,
    shape: Shape,
    onChoose: () -> Unit,
    onInstall: () -> Unit,
    onOpen: (String) -> Unit,
    onDeleteFile: () -> Unit,
) {
    val context = LocalContext.current
    val picked = state.picked
    val phase = state.phase
    val busy = phase is Phase.Installing || phase is Phase.Reading

    Card(Modifier.fillMaxWidth(), shape = shape, colors = CardDefaults.cardColors(containerColor = Layering.item)) {
        Column(Modifier.padding(16.dp).animateContentSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {

            // Picked APK details
            if (picked != null) {
                Column {
                    Text(
                        picked.info.appName,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    DetailLine(stringResource(R.string.apk_installer_package, picked.info.packageName))
                    DetailLine(stringResource(R.string.apk_installer_version, picked.info.versionName))
                    DetailLine(stringResource(R.string.apk_installer_size, Formatter.formatShortFileSize(context, picked.sizeBytes)))
                    picked.installedVersionName?.let { DetailLine(stringResource(R.string.git_installed, it)) }
                }
            }

            // Phase status
            when (phase) {
                Phase.Reading -> {
                    Text(stringResource(R.string.apk_installer_reading), style = MaterialTheme.typography.bodyMedium)
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }

                is Phase.Installing -> {
                    Text(
                        stringResource(R.string.apk_installer_installing_percent, (phase.progress * PERCENT).toInt()),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    LinearProgressIndicator(progress = { phase.progress }, modifier = Modifier.fillMaxWidth())
                }

                Phase.Done -> Text(
                    stringResource(R.string.apk_installer_success),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                )

                Phase.Invalid -> ErrorText(stringResource(R.string.git_error_not_apk))

                is Phase.Failed -> ErrorText(
                    phase.message?.let { stringResource(R.string.apk_installer_failed_detail, stringResource(R.string.apk_installer_failed, phase.code), it) }
                        ?: stringResource(R.string.apk_installer_failed, phase.code),
                )

                Phase.Idle -> Unit
            }

            // Why the last delete attempt failed; its button stays offered in the row below
            if (state.sourceFile == SourceFile.DeleteFailed) {
                ErrorText(stringResource(R.string.apk_installer_delete_failed))
            }

            // Install, Retry, or the Delete file and Open row once installed
            if (picked != null) {
                val installed = phase == Phase.Done

                if (installed) {
                    // Deleted is confirmed by a toast, so the row just drops that button
                    val canDelete = state.sourceFile == SourceFile.Deletable || state.sourceFile == SourceFile.DeleteFailed
                    val canOpen = context.canOpenApp(picked.info.packageName)

                    if (canDelete || canOpen) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {

                            // Delete file button
                            if (canDelete) {
                                DeleteFileButton(onDeleteFile)
                            }

                            // Open button
                            if (canOpen) {
                                Button(onClick = { onOpen(picked.info.packageName) }) { ButtonContent(Icons.Rounded.PlayArrow, R.string.action_open) }
                            }
                        }
                    }
                } else {
                    val failed = phase is Phase.Failed

                    Button(onClick = onInstall, enabled = !busy && state.shizuku == ShizukuStatus.Ready) {
                        ButtonContent(if (failed) Icons.Rounded.Refresh else Icons.Rounded.InstallMobile, if (failed) R.string.action_retry else R.string.action_install)
                    }
                }
            }
        }
    }

    // Choose another file, under the file card
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        FilledTonalButton(onClick = onChoose, enabled = !busy) {
            ButtonContent(Icons.Rounded.FolderOpen, if (picked == null) R.string.apk_installer_choose else R.string.apk_installer_replace)
        }
    }
}

/**
 * The rounded scalloped badge of the Shizuku card in [badgeColor], with [glyph] on top in [glyphColor].
 */
@Composable
private fun ShizukuBadge(glyph: ImageVector, badgeColor: Color, glyphColor: Color) {
    Box(Modifier.size(ShizukuBadgeSize), contentAlignment = Alignment.Center) {
        Icon(ScallopedBadgeIcon, contentDescription = null, tint = badgeColor, modifier = Modifier.fillMaxSize())
        Icon(glyph, contentDescription = null, tint = glyphColor, modifier = Modifier.size(ShizukuBadgeGlyphSize))
    }
}

/**
 * Error-toned button that deletes the file the installed APK was picked from.
 */
@Composable
private fun DeleteFileButton(onClick: () -> Unit) {
    FilledTonalButton(
        onClick = onClick,
        colors = ButtonDefaults.filledTonalButtonColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
        ),
    ) { ButtonContent(Icons.Rounded.Delete, R.string.apk_installer_delete_file) }
}

/**
 * One muted single-line detail label.
 */
@Composable
private fun DetailLine(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/**
 * Error-colored message.
 */
@Composable
private fun ErrorText(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
}

/**
 * Icon and label for the inside of a button.
 */
@Composable
private fun ButtonContent(icon: ImageVector, @StringRes label: Int) {
    // Icon
    Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))

    Spacer(Modifier.width(6.dp))

    // Label
    Text(stringResource(label), style = MaterialTheme.typography.labelLarge, maxLines = 1, softWrap = false)
}

/**
 * Starts the Shizuku app so the user can start its service.
 */
private fun Context.launchShizuku() {
    packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE)?.let {
        runCatching { startActivity(it) }.onFailure { e -> Log.w(TAG, "Could not open Shizuku", e) }
    }
}

/**
 * Opens the Shizuku website in the browser.
 */
private fun Context.openShizukuPage() {
    runCatching {
        startActivity(Intent(Intent.ACTION_VIEW, SHIZUKU_URL.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.onFailure { e -> Log.w(TAG, "Could not open $SHIZUKU_URL", e) }
}
