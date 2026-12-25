package io.github.aedev.flow.ui.components.profiles

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.outlined.ManageAccounts
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import coil3.compose.AsyncImage
import io.github.aedev.flow.data.auth.GoogleAuthManager
import kotlinx.coroutines.launch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.aedev.flow.R
import io.github.aedev.flow.data.profile.Profile
import io.github.aedev.flow.data.profile.ProfileRegistry
import io.github.aedev.flow.data.profile.displayName
import io.github.aedev.flow.ui.components.layout.LocalFlowSnackbarHostState
import io.github.aedev.flow.ui.components.settings.SettingsDestination
import io.github.aedev.flow.ui.components.settings.SettingsTarget
import io.github.aedev.flow.ui.components.shared.FlowNavRow
import io.github.aedev.flow.ui.components.shared.FlowRowGroup
import io.github.aedev.flow.ui.components.shared.FlowSectionHeader
import io.github.aedev.flow.ui.components.shared.FlowSegmentedGap
import io.github.aedev.flow.ui.components.shared.flowRowGroupShape
import io.github.aedev.flow.ui.components.shared.quickactions.QuickActionRow
import io.github.aedev.flow.ui.components.shared.quickactions.QuickActionsGroup
import io.github.aedev.flow.ui.components.shared.quickactions.QuickActionsSheet

private val TopBarAvatarSize = 32.dp
private val FooterPadding = 20.dp
private val GroupSpacing = 16.dp

/** Tells why a switch through [viewModel] didn't happen. */
@Composable
fun SwitchRefusals(viewModel: ProfileSwitchViewModel) {
    val refused by viewModel.refused.collectAsStateWithLifecycle()
    val snackbarHostState = LocalFlowSnackbarHostState.current
    val refusedText = refused?.let { stringResource(switchRefusalText(it.reason)) }
    LaunchedEffect(refused) {
        if (refusedText == null) return@LaunchedEffect
        try {
            snackbarHostState?.showSnackbar(refusedText)
        } finally {
            viewModel.consumeRefused()
        }
    }
}

/**
 * Top-bar Google Account avatar action showing the synced Google Account profile photo and
 * opening the Google Account sheet (details, sync refresh, settings, sign out).
 */
@Composable
fun ProfileTopBarAction(
    withSettings: Boolean,
    onOpenSettings: () -> Unit,
    onOpenSettingsPage: (SettingsTarget) -> Unit,
    viewModel: ProfileSwitchViewModel,
) {
    val session by GoogleAuthManager.session.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var open by rememberSaveable { mutableStateOf(false) }
    val displayName = session.accountName.ifBlank { "Google Account" }

    IconButton(
        onClick = { open = true },
        modifier = Modifier.semantics { contentDescription = displayName },
    ) {
        if (session.avatarUrl.isNotBlank()) {
            AsyncImage(
                model = session.avatarUrl,
                contentDescription = displayName,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(TopBarAvatarSize).clip(CircleShape),
            )
        } else {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.size(TopBarAvatarSize),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = displayName.firstOrNull()?.uppercaseChar()?.toString() ?: "G",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
            }
        }
    }

    if (open) {
        QuickActionsSheet(onDismiss = { open = false }) { sheet ->
            FlowSectionHeader(text = "Google Account")
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
            ) {
                if (session.avatarUrl.isNotBlank()) {
                    AsyncImage(
                        model = session.avatarUrl,
                        contentDescription = displayName,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.size(52.dp).clip(CircleShape),
                    )
                } else {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier.size(52.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = displayName.firstOrNull()?.uppercaseChar()?.toString() ?: "G",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                        }
                    }
                }
                Spacer(Modifier.width(14.dp))
                Column {
                    Text(
                        text = displayName,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    val subtitle = session.accountHandle.ifBlank { session.accountEmail }
                    if (subtitle.isNotBlank()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(
                        text = "Synced with YouTube & YouTube Music",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }

            Spacer(Modifier.height(GroupSpacing))
            QuickActionsGroup(
                title = null,
                rows =
                    buildList {
                        add(
                            QuickActionRow("google.refresh") { shape ->
                                FlowNavRow(
                                    title = "Refresh Google Account",
                                    onClick = {
                                        sheet.close()
                                        scope.launch { GoogleAuthManager.refreshProfile() }
                                    },
                                    showChevron = false,
                                    leadingIcon = Icons.Outlined.Sync,
                                    shape = shape,
                                )
                            },
                        )
                        if (withSettings) {
                            add(
                                QuickActionRow("google.settings") { shape ->
                                    FlowNavRow(
                                        title = stringResource(R.string.settings),
                                        onClick = {
                                            sheet.close()
                                            onOpenSettings()
                                        },
                                        leadingIcon = Icons.Outlined.Settings,
                                        shape = shape,
                                    )
                                },
                            )
                        }
                        add(
                            QuickActionRow("google.signout") { shape ->
                                FlowNavRow(
                                    title = "Sign out",
                                    onClick = {
                                        sheet.close()
                                        scope.launch { GoogleAuthManager.signOut() }
                                    },
                                    showChevron = false,
                                    leadingIcon = Icons.AutoMirrored.Outlined.Logout,
                                    shape = shape,
                                )
                            },
                        )
                    },
            )
            Spacer(Modifier.height(FooterPadding))
        }
    }
}

@Composable
internal fun ProfileSwitchSheet(
    profiles: List<Profile>,
    runningId: String,
    onSwitch: (String) -> Unit,
    onAdd: () -> Unit,
    onManage: () -> Unit,
    onDismiss: () -> Unit,
    onOpenSettings: (() -> Unit)? = null,
) {
    // Kept for binary compatibility; ProfileTopBarAction now renders the Google Account sheet directly.
    onDismiss()
}

/**
 * The profile in use, with the others folded beneath it: one card until it is opened, so the sheet stays short
 * however many profiles there are. With a single profile there is nothing to open, and no arrow.
 */
@Composable
private fun ProfileDropdown(
    profiles: List<Profile>,
    runningId: String,
    onSwitch: (String) -> Unit,
) {
    val context = LocalContext.current
    val running = profiles.firstOrNull { it.id == runningId } ?: return
    val others = profiles.filterNot { it.id == runningId }
    var expanded by rememberSaveable { mutableStateOf(false) }
    val visibility = remember { MutableTransitionState(false) }
    visibility.targetState = expanded
    // The first card joins the rows below only while they are on screen, including while they fold away.
    val joined = visibility.currentState || visibility.targetState
    val sizeSpec = MaterialTheme.motionScheme.defaultEffectsSpec<IntSize>()
    val fadeSpec = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()

    FlowRowGroup {
        Column {
            FlowNavRow(
                title = running.displayName(context),
                supportingText = stringResource(R.string.profiles_in_use),
                onClick = { if (others.isNotEmpty()) expanded = !expanded },
                selected = true,
                showChevron = false,
                leadingContent = { ProfileAvatar(running) },
                trailingContent =
                    if (others.isEmpty()) {
                        null
                    } else {
                        {
                            Icon(
                                imageVector = if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                                contentDescription =
                                    stringResource(
                                        if (expanded) R.string.profiles_hide_others else R.string.profiles_show_others,
                                    ),
                            )
                        }
                    },
                shape = flowRowGroupShape(index = 0, count = if (joined) profiles.size else 1),
            )
            AnimatedVisibility(
                visibleState = visibility,
                enter = expandVertically(sizeSpec) + fadeIn(fadeSpec),
                exit = shrinkVertically(sizeSpec) + fadeOut(fadeSpec),
            ) {
                Column(
                    modifier = Modifier.padding(top = FlowSegmentedGap),
                    verticalArrangement = Arrangement.spacedBy(FlowSegmentedGap),
                ) {
                    others.forEachIndexed { index, profile ->
                        FlowNavRow(
                            title = profile.displayName(context),
                            onClick = { onSwitch(profile.id) },
                            showChevron = false,
                            leadingContent = { ProfileAvatar(profile) },
                            shape = flowRowGroupShape(index = index + 1, count = profiles.size),
                        )
                    }
                }
            }
        }
    }
}
