/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.ui.screens.circle

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.nodes.R
import app.nodes.ui.components.PillButton
import app.nodes.ui.components.PillStyle
import app.nodes.ui.theme.SpartialSpacing
import app.nodes.ui.theme.SpartialType
import app.nodes.ui.theme.SpartialWhite

/**
 * Create or edit the local Circle profile: a display name and an optional logo,
 * with a preview of how the user appears on a story. Reached the first time
 * Circle needs a profile and again from Settings.
 */
@Composable
fun CircleProfileSetupScreen(
    onDone: () -> Unit,
    onBack: () -> Unit,
    viewModel: CircleProfileViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    LaunchedEffect(viewModel) {
        viewModel.saved.collect { onDone() }
    }

    val pickLogo = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri -> viewModel.onAvatarPicked(uri) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(CircleBackground)
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = SpartialSpacing.gutter),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = SpartialSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = stringResource(R.string.cd_back),
                    tint = SpartialWhite,
                )
            }
        }

        Text(
            text = stringResource(R.string.circle_profile_title),
            style = MaterialTheme.typography.headlineMedium,
            color = SpartialWhite,
            modifier = Modifier.padding(top = SpartialSpacing.xs),
        )
        Text(
            text = stringResource(R.string.circle_profile_subtitle),
            style = MaterialTheme.typography.bodyMedium,
            color = CircleMuted,
            modifier = Modifier.padding(top = SpartialSpacing.xs),
        )

        Spacer(Modifier.height(SpartialSpacing.xl))

        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            StoryRing(size = 120.dp, seen = true, dashed = true) {
                if (state.avatarPath != null) {
                    CircleAvatar(
                        name = state.displayName.ifBlank { "?" },
                        avatarPath = state.avatarPath,
                        size = 104.dp,
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(104.dp)
                            .background(CircleRaised, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = null,
                            tint = CircleAccent,
                            modifier = Modifier.size(34.dp),
                        )
                    }
                }
            }
            Spacer(Modifier.height(SpartialSpacing.md))
            PillButton(
                text = stringResource(R.string.circle_profile_upload),
                onClick = {
                    pickLogo.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                    )
                },
                style = PillStyle.Glass,
            )
        }

        Spacer(Modifier.height(SpartialSpacing.xl))

        // How the profile reads on a story.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(CircleSurface)
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircleAvatar(
                name = state.displayName.ifBlank { "?" },
                avatarPath = state.avatarPath,
                size = 44.dp,
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = state.displayName.trim().ifBlank {
                        stringResource(R.string.circle_profile_name_placeholder)
                    },
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = SpartialWhite,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = stringResource(R.string.circle_profile_preview_caption),
                    style = MaterialTheme.typography.bodySmall,
                    color = CircleMuted,
                )
            }
        }

        Spacer(Modifier.height(SpartialSpacing.xl))

        Text(
            text = stringResource(R.string.circle_profile_display_name),
            style = MaterialTheme.typography.titleSmall,
            color = SpartialWhite,
        )
        Spacer(Modifier.height(SpartialSpacing.xs))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(CircleRaised)
                .padding(horizontal = 16.dp, vertical = 14.dp),
        ) {
            if (state.displayName.isEmpty()) {
                Text(
                    text = stringResource(R.string.circle_profile_name_placeholder),
                    style = MaterialTheme.typography.bodyLarge,
                    color = CircleMuted,
                )
            }
            BasicTextField(
                value = state.displayName,
                onValueChange = viewModel::onNameChange,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = SpartialWhite),
                cursorBrush = SolidColor(CircleAccent),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Spacer(Modifier.height(SpartialSpacing.xs))
        Text(
            text = state.errorRes?.let { stringResource(it) }
                ?: stringResource(R.string.circle_profile_helper),
            style = MaterialTheme.typography.bodySmall,
            color = if (state.errorRes != null) SpartialWhite else CircleMuted,
        )

        Spacer(Modifier.height(SpartialSpacing.xl))

        PillButton(
            text = stringResource(R.string.circle_profile_create),
            onClick = viewModel::save,
            enabled = state.canSave && !state.saving,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(SpartialSpacing.xs))
        TextButton(
            onClick = viewModel::skipLogo,
            enabled = state.canSave && !state.saving,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = stringResource(R.string.circle_profile_skip_logo),
                style = SpartialType.pill,
                color = CircleMuted,
            )
        }
        Spacer(Modifier.height(SpartialSpacing.xxl))
    }
}
