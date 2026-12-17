package com.apktrial.app.ui

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween

/**
 * Единый набор переходов приложения.
 *
 * Принципы производительности:
 * - анимируются только прозрачность, масштаб и сдвиг (graphicsLayer), без пересчёта раскладки;
 * - один набор кривых (Material emphasized), без пружин с перерегулированием;
 * - при выключенной анимации переходы мгновенные, без лишней работы.
 *
 * Все длительности и кривые здесь, в одном месте.
 */
object AppTransitions {
    /** Выход быстрого замедления: приход элементов. */
    private val decelerate = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1.0f)
    /** Ускорение: уход элементов. */
    private val accelerate = CubicBezierEasing(0.3f, 0.0f, 0.8f, 0.15f)

    private const val ENTER_MS = 280
    private const val EXIT_MS = 200

    private val enterFloat = tween<Float>(durationMillis = ENTER_MS, easing = decelerate)
    private val exitFloat = tween<Float>(durationMillis = EXIT_MS, easing = accelerate)
    private val enterOffset = tween<androidx.compose.ui.unit.IntOffset>(durationMillis = ENTER_MS, easing = decelerate)
    private val exitOffset = tween<androidx.compose.ui.unit.IntOffset>(durationMillis = EXIT_MS, easing = accelerate)

    /** Переход между экранами: новый экран приходит снизу и «наплывает» масштабом, старый гаснет. */
    fun screen(animate: Boolean): ContentTransform {
        if (!animate) return EnterTransition.None togetherWith ExitTransition.None
        val enter = fadeIn(animationSpec = enterFloat) +
            scaleIn(animationSpec = enterFloat, initialScale = 0.97f) +
            slideInVertically(animationSpec = enterOffset, initialOffsetY = { it / 18 })
        val exit = fadeOut(animationSpec = exitFloat) +
            scaleOut(animationSpec = exitFloat, targetScale = 0.985f)
        return enter togetherWith exit
    }

    /** Шторка появляется сверху вниз (выезжает из-за верхнего края). */
    fun sheetEnter(animate: Boolean): EnterTransition =
        if (!animate) EnterTransition.None
        else fadeIn(animationSpec = enterFloat) +
            slideInVertically(animationSpec = enterOffset, initialOffsetY = { -it })

    /** Шторка уходит обратно вверх. */
    fun sheetExit(animate: Boolean): ExitTransition =
        if (!animate) ExitTransition.None
        else fadeOut(animationSpec = exitFloat) +
            slideOutVertically(animationSpec = exitOffset, targetOffsetY = { -it })
}
