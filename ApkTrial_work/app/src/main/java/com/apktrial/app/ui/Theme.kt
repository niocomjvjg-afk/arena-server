package com.apktrial.app.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp

// --- Motion ---
// Мягкие спецификации анимаций: нажатие пружинит без рывка (вместо резкого tween 90 мс),
// переходы идут с ease-out кривой. Отключённые анимации в настройках подменяются snap().
val PressSpring = spring<Float>(dampingRatio = 0.62f, stiffness = 420f)
val SoftEnter = tween<Float>(durationMillis = 320, easing = FastOutSlowInEasing)
val SoftExit = tween<Float>(durationMillis = 220, easing = FastOutSlowInEasing)

// Единые длительности: все переходы в приложении берут значения отсюда,
// а не придуманные на месте числа.
const val MOTION_FAST_MS = 160   // исчезновение, мелкие изменения
const val MOTION_STD_MS = 260    // появление элементов, смена текста
const val MOTION_SLOW_MS = 420   // крупные переходы (экраны, листы)
val MotionFast = tween<Float>(durationMillis = MOTION_FAST_MS, easing = FastOutSlowInEasing)
val MotionStd = tween<Float>(durationMillis = MOTION_STD_MS, easing = FastOutSlowInEasing)
val MotionSlow = tween<Float>(durationMillis = MOTION_SLOW_MS, easing = FastOutSlowInEasing)
val ColorChange = tween<Color>(durationMillis = MOTION_STD_MS, easing = FastOutSlowInEasing)
// Пружина для изменения размера блоков (раскрытие, рост панели): мягко, без перелёта.
val ExpandSpring = spring<androidx.compose.ui.unit.IntSize>(dampingRatio = 0.85f, stiffness = 380f)
// Типизированные версии для размеров и смещений (нужны expandVertically, slideInVertically).
val SizeStd = tween<IntSize>(durationMillis = MOTION_STD_MS, easing = FastOutSlowInEasing)
val SizeFast = tween<IntSize>(durationMillis = MOTION_FAST_MS, easing = FastOutSlowInEasing)
val OffsetStd = tween<IntOffset>(durationMillis = MOTION_STD_MS, easing = FastOutSlowInEasing)
val OffsetFast = tween<IntOffset>(durationMillis = MOTION_FAST_MS, easing = FastOutSlowInEasing)
val OffsetSlow = tween<IntOffset>(durationMillis = MOTION_SLOW_MS, easing = FastOutSlowInEasing)

/**
 * Возвращает нужную спецификацию или мгновенный переход, если анимации выключены в настройках.
 * Так одно правило работает везде, и не нужно повторять if (animationsEnabled) ... else snap().
 */
fun <T> motion(enabled: Boolean, spec: FiniteAnimationSpec<T>): FiniteAnimationSpec<T> =
    if (enabled) spec else snap()

// --- Hyper-Cool Palette ---
val PurpleAccent = Color(0xFF7C3AED)
val PurpleDeep = Color(0xFF5B21B6)
val PurplePrimary = Color(0xFF8B5CF6)
val PurpleGlow = Color(0xFFA78BFA)

// --- Dark theme colors ---
val BgDark = Color(0xFF0A0A0F)
val SurfaceDark = Color(0xFF12121A)
val SurfaceElevated = Color(0xFF1A1A2E)
val TextPrimary = Color(0xFFF0F0F5)
val TextSecondary = Color(0xFF8E8E99)
val ErrorRed = Color(0xFFEF4444)
val SuccessGreen = Color(0xFF22C55E)

// --- Light theme colors ---
val BgLight = Color(0xFFFFFFFF) // Pure white as requested
val SurfaceLight = Color(0xFFF8F9FA)
val SurfaceElevatedLight = Color(0xFFF1F3F5)
val TextPrimaryLight = Color(0xFF1A1A2E)
val TextSecondaryLight = Color(0xFF6B7280)

// --- UI Constants ---
val CornerLarge = 24.dp
val CornerMedium = 16.dp
val CornerSmall = 12.dp

// --- Hammer Logo Colors ---
// Adapt to text color: Black in light theme, White in dark theme
fun getHammerColor(isLight: Boolean): Color {
    return if (isLight) Color.Black else Color.White
}
