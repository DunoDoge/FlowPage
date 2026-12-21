package com.dunodoge.flowpage.core.ui.semantics

import androidx.compose.foundation.layout.sizeIn
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * Accessibility helpers shared by every interactive component (design D05 / task 5.6).
 *
 * [minTouchTarget] enforces the 48dp x 48dp minimum hit region required by the shell spec without
 * changing the visual size of small icon/row controls. Components should compose this *before* their
 * own padding so the touch region covers the whole target.
 */
fun Modifier.minTouchTarget(): Modifier = this.sizeIn(minWidth = 48.dp, minHeight = 48.dp)