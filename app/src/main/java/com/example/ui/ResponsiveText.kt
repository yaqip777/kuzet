package com.example.ui

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.sp

/**
 * Renders a single-line [Text] that automatically scales down smoothly between [style.fontSize]
 * and [minFontSize] when horizontal space is tight (e.g., narrow 320dp screens or longer words
 * in Uzbek, Karakalpak, Kazakh, or Russian), preventing mid-word breaks and unwanted two-line wraps.
 */
@Composable
fun SingleLineAutoText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    color: Color = Color.Unspecified,
    minFontSize: TextUnit = 10.sp,
    textAlign: TextAlign? = null,
) {
    val textMeasurer = rememberTextMeasurer()
    val density = LocalDensity.current

    val contentAlignment = when (textAlign) {
        TextAlign.Center -> Alignment.Center
        TextAlign.End, TextAlign.Right -> Alignment.CenterEnd
        else -> Alignment.CenterStart
    }

    BoxWithConstraints(
        modifier = modifier,
        contentAlignment = contentAlignment
    ) {
        val hasBoundedWidth = constraints.hasBoundedWidth && constraints.maxWidth > 0
        val maxWidthPx = constraints.maxWidth

        val baseFontSizeSp = if (style.fontSize.isSpecified) style.fontSize.value else 14f
        val minFontSizeSp = if (minFontSize.isSpecified) {
            minFontSize.value.coerceAtMost(baseFontSizeSp)
        } else {
            10f
        }
        val baseLetterSpacingSp = if (style.letterSpacing.isSpecified) style.letterSpacing.value else 0f

        val fittedStyle = remember(
            text,
            style,
            maxWidthPx,
            hasBoundedWidth,
            minFontSizeSp,
            density.fontScale,
            density.density
        ) {
            if (!hasBoundedWidth) {
                style
            } else {
                var currentSp = baseFontSizeSp
                var chosenStyle = style
                val step = 0.5f

                while (currentSp >= minFontSizeSp) {
                    val scaleRatio = if (baseFontSizeSp > 0f) currentSp / baseFontSizeSp else 1f
                    val candidateLetterSpacing = (baseLetterSpacingSp * scaleRatio).sp
                    val candidateLineHeight = if (style.lineHeight.isSpecified) {
                        (style.lineHeight.value * scaleRatio).sp
                    } else {
                        style.lineHeight
                    }
                    val candidate = style.copy(
                        fontSize = currentSp.sp,
                        letterSpacing = candidateLetterSpacing,
                        lineHeight = candidateLineHeight
                    )
                    val measured = textMeasurer.measure(
                        text = text,
                        style = candidate,
                        softWrap = false,
                        maxLines = 1,
                        constraints = Constraints(maxWidth = maxWidthPx)
                    )
                    chosenStyle = candidate
                    if (!measured.didOverflowWidth || currentSp <= minFontSizeSp) {
                        break
                    }
                    currentSp = (currentSp - step).coerceAtLeast(minFontSizeSp)
                }
                chosenStyle
            }
        }

        Text(
            text = text,
            style = fittedStyle,
            color = color,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            textAlign = textAlign
        )
    }
}
