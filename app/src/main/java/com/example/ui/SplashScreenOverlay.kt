package com.example.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.ui.theme.SpaceGroteskFontFamily
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private val SplashDarkNavy = Color(0xFF081018)
private val SplashEmerald = Color(0xFF10B981)
private val SplashEmeraldBright = Color(0xFF6EE7B7)
private val SplashEmeraldDeep = Color(0xFF059669)

/**
 * Full-screen animated splash overlay rendered directly inside [com.example.MainActivity].
 *
 * Timeline (~1800ms total before fading out):
 * - 0ms–600ms: Shield/camera logo springs from `0.5f` -> `1.0f` (`Spring.DampingRatioMediumBouncy`)
 *   while emerald pulse rings expand outward behind it.
 * - 300ms–900ms: Localized app name & subtitle slide up and fade in beneath the logo,
 *   accompanied by a subtle horizontal loading shimmer/progress bar.
 * - 1800ms: Invokes [onFinished] so the host triggers `fadeOut(tween(400))`.
 */
@Composable
fun SplashScreenOverlay(
    isDark: Boolean,
    onFinished: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val backgroundColor = if (isDark) SplashDarkNavy else MaterialTheme.colorScheme.background
    val emeraldAccent = if (isDark) SplashEmerald else SplashEmeraldDeep
    val titleColor = if (isDark) Color(0xFFF1F5F9) else MaterialTheme.colorScheme.onBackground
    val trackColor = if (isDark) {
        Color.White.copy(alpha = 0.10f)
    } else {
        emeraldAccent.copy(alpha = 0.14f)
    }

    val logoScale = remember { Animatable(0.5f) }
    val logoAlpha = remember { Animatable(0f) }
    val pulseRingOne = remember { Animatable(0f) }
    val pulseRingTwo = remember { Animatable(0f) }
    val titleAlpha = remember { Animatable(0f) }
    val titleSlideFraction = remember { Animatable(1f) }
    val progressValue = remember { Animatable(0f) }

    val density = LocalDensity.current
    val slideDistancePx = remember(density) { with(density) { 28.dp.toPx() } }

    val infiniteTransition = rememberInfiniteTransition(label = "splashShimmerTransition")
    val shimmerPosition by infiniteTransition.animateFloat(
        initialValue = -0.35f,
        targetValue = 1.35f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 950, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "splashShimmerOffset"
    )

    LaunchedEffect(Unit) {
        // 0ms–600ms: Spring bounce logo scale (0.5f -> 1.0f) + crisp fade-in
        launch {
            logoScale.animateTo(
                targetValue = 1.0f,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioMediumBouncy,
                    stiffness = Spring.StiffnessLow
                )
            )
        }
        launch {
            logoAlpha.animateTo(
                targetValue = 1.0f,
                animationSpec = tween(durationMillis = 320, easing = FastOutSlowInEasing)
            )
        }

        // Expanding emerald camera-shutter pulse rings behind the shield
        launch {
            pulseRingOne.animateTo(
                targetValue = 1.0f,
                animationSpec = tween(durationMillis = 1200, easing = FastOutSlowInEasing)
            )
        }
        launch {
            delay(280L)
            pulseRingTwo.animateTo(
                targetValue = 1.0f,
                animationSpec = tween(durationMillis = 1200, easing = FastOutSlowInEasing)
            )
        }

        // 300ms–900ms: App name upward slide + fade-in, plus loading shimmer bar
        launch {
            delay(300L)
            launch {
                titleAlpha.animateTo(
                    targetValue = 1.0f,
                    animationSpec = tween(durationMillis = 550, easing = FastOutSlowInEasing)
                )
            }
            launch {
                titleSlideFraction.animateTo(
                    targetValue = 0f,
                    animationSpec = tween(durationMillis = 600, easing = FastOutSlowInEasing)
                )
            }
            launch {
                progressValue.animateTo(
                    targetValue = 1.0f,
                    animationSpec = tween(durationMillis = 1420, easing = FastOutSlowInEasing)
                )
            }
        }

        // Total visible splash hold (~1800ms) before fading out
        delay(1800L)
        onFinished()
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(backgroundColor)
            .background(
                Brush.radialGradient(
                    colors = listOf(
                        emeraldAccent.copy(alpha = if (isDark) 0.16f else 0.10f),
                        Color.Transparent
                    )
                )
            )
            // Absorb pointer events so taps during the splash do not reach underlying screens
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {}
            )
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .testTag("splash_screen_container"),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.padding(horizontal = 32.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.size(220.dp)
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val baseRadius = size.minDimension * 0.26f
                    val maxExpansion = size.minDimension * 0.23f

                    if (pulseRingOne.value > 0f && pulseRingOne.value < 1f) {
                        val p1 = pulseRingOne.value
                        drawCircle(
                            color = emeraldAccent.copy(alpha = (1f - p1) * 0.65f),
                            radius = baseRadius + (maxExpansion * p1),
                            style = Stroke(width = 3.dp.toPx())
                        )
                    }

                    if (pulseRingTwo.value > 0f && pulseRingTwo.value < 1f) {
                        val p2 = pulseRingTwo.value
                        drawCircle(
                            color = emeraldAccent.copy(alpha = (1f - p2) * 0.42f),
                            radius = baseRadius + (maxExpansion * 0.9f * p2),
                            style = Stroke(width = 2.dp.toPx())
                        )
                    }

                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                emeraldAccent.copy(alpha = 0.26f * logoAlpha.value),
                                Color.Transparent
                            )
                        ),
                        radius = size.minDimension * 0.44f
                    )
                }

                Surface(
                    shape = RoundedCornerShape(28.dp),
                    color = if (isDark) Color(0xFF0E1824) else MaterialTheme.colorScheme.surface,
                    border = BorderStroke(
                        width = 1.5.dp,
                        color = emeraldAccent.copy(alpha = 0.55f)
                    ),
                    shadowElevation = if (isDark) 18.dp else 10.dp,
                    modifier = Modifier
                        .size(116.dp)
                        .graphicsLayer {
                            scaleX = logoScale.value
                            scaleY = logoScale.value
                            alpha = logoAlpha.value
                        }
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.img_sentinel_icon_1796833206546),
                        contentDescription = stringResource(R.string.cd_sentinel_hero),
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(28.dp))
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.graphicsLayer {
                    alpha = titleAlpha.value
                    translationY = titleSlideFraction.value * slideDistancePx
                }
            ) {
                SingleLineAutoText(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.displaySmall.copy(
                        fontFamily = SpaceGroteskFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 31.sp,
                        letterSpacing = (-0.4).sp,
                    ),
                    color = titleColor,
                    minFontSize = 20.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("splash_app_name")
                )

                Spacer(modifier = Modifier.height(6.dp))

                SingleLineAutoText(
                    text = stringResource(R.string.app_subtitle),
                    style = MaterialTheme.typography.labelMedium.copy(
                        letterSpacing = 1.1.sp,
                    ),
                    color = emeraldAccent,
                    minFontSize = 9.5.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(22.dp))

                // Subtle horizontal loading shimmer / progress bar
                BoxWithConstraints(
                    modifier = Modifier
                        .width(156.dp)
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(trackColor)
                ) {
                    val trackWidthPx = with(density) { maxWidth.toPx() }
                    val highlightWidth = 54.dp
                    val highlightWidthPx = with(density) { highlightWidth.toPx() }

                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(fraction = progressValue.value.coerceIn(0.05f, 1f))
                            .clip(CircleShape)
                            .background(
                                Brush.horizontalGradient(
                                    colors = listOf(
                                        emeraldAccent.copy(alpha = 0.78f),
                                        SplashEmeraldBright
                                    )
                                )
                            )
                    )

                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .width(highlightWidth)
                            .offset {
                                IntOffset(
                                    x = ((trackWidthPx + highlightWidthPx) * shimmerPosition - highlightWidthPx)
                                        .roundToInt(),
                                    y = 0
                                )
                            }
                            .background(
                                Brush.horizontalGradient(
                                    colors = listOf(
                                        Color.Transparent,
                                        Color.White.copy(alpha = 0.55f),
                                        Color.Transparent
                                    )
                                )
                            )
                    )
                }
            }
        }
    }
}
