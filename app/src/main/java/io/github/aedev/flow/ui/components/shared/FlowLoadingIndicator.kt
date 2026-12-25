/*
 * Copyright (C) 2025-2026 Flow | A-EDev
 *
 * This file is part of Flow (https://github.com/Flow-Tube/Flow).
 */

package io.github.aedev.flow.ui.components.shared

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.LoadingIndicatorDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProgressIndicatorDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** The Appearance switch that swaps the M3 Expressive loading indicator for the circular one. */
val LocalClassicLoadingIndicator = staticCompositionLocalOf { false }

/**
 * The app's indeterminate loading mark: the M3 Expressive [LoadingIndicator], or the circular
 * progress indicator while [LocalClassicLoadingIndicator] is on.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun FlowSpinner(
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
) {
    if (LocalClassicLoadingIndicator.current) {
        CircularProgressIndicator(modifier = modifier, color = color.takeOrElse { ProgressIndicatorDefaults.circularColor })
    } else {
        LoadingIndicator(modifier = modifier, color = color.takeOrElse { LoadingIndicatorDefaults.indicatorColor })
    }
}

/**
 * Full-surface loading state with MyTube branding and smooth M3 Expressive animation.
 */
@Composable
fun FlowLoadingIndicator(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            FlowLogo(modifier = Modifier.width(64.dp))
            Text(
                text = "MyTube",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground,
            )
            FlowSpinner()
        }
    }
}

/**
 * Inline loading row for a feed continuation or a paged list tail.
 */
@Composable
fun FlowFeedProgress(modifier: Modifier = Modifier) {
    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(vertical = 24.dp),
        contentAlignment = Alignment.Center,
    ) {
        FlowSpinner()
    }
}
