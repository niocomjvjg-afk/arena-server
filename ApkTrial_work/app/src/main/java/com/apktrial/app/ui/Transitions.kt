package com.apktrial.app.ui

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween


object AppTransitions {

    private val decelerate = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1.0f)

    private val accelerate = CubicBezierEasing(0.3f, 0.8f, 0.8f, 0.15f)

    private const val ENTER_MS = 220
    private const val EXIT_MS = 160

    private val enterFloat = tween<Float>(durationMillis = ENTER_MS, easing = decelerate)
    private val exitFloat = tween<Float>(durationMillis = EXIT_MS, easing = accelerate)
    private val enterOffset = tween<androidx.compose.ui.unit.IntOffset>(durationMillis = ENTER_MS, easing = decelerate)
    private val exitOffset = tween<androidx.compose.ui.unit.IntOffset>(durationMillis = EXIT_MS, easing = accelerate)


    fun screen(animate: Boolean): ContentTransform {
        if (!animate) return EnterTransition.None togetherWith ExitTransition.None
        val enter = fadeIn(animationSpec = enterFloat)
        val exit = fadeOut(animationSpec = exitFloat)
        return enter togetherWith exit
    }


    fun sheetEnter(animate: Boolean): EnterTransition =
        if (!animate) EnterTransition.None
        else fadeIn(animationSpec = enterFloat) +
            slideInVertically(animationSpec = enterOffset, initialOffsetY = { -it })


    fun sheetExit(animate: Boolean): ExitTransition =
        if (!animate) ExitTransition.None
        else fadeOut(animationSpec = exitFloat) +
            slideOutVertically(animationSpec = exitOffset, targetOffsetY = { -it })
}
