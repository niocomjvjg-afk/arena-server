package com.apktrial.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import kotlinx.coroutines.delay

/** Короткие сообщения внутри приложения вместо системного Toast. */
object AppToast {
    private var counter = 0
    val message = mutableStateOf<Pair<Int, String>?>(null)

    fun show(text: String) {
        counter++
        message.value = counter to text
    }
}

/** Выводит текущее сообщение поверх экрана. Popup — отдельный слой, не влияет на раскладку. */
@Composable
fun AppToastHost() {
    val current = AppToast.message.value
    LaunchedEffect(current?.first) {
        if (current != null) {
            delay(2200)
            if (AppToast.message.value?.first == current.first) AppToast.message.value = null
        }
    }
    if (current != null) {
        Popup(alignment = Alignment.BottomCenter, offset = IntOffset(0, -220)) {
            Text(
                current.second,
                color = Color.White,
                fontSize = 14.sp,
                modifier = Modifier
                    .background(Color(0xFF2A2A3D), RoundedCornerShape(14.dp))
                    .padding(horizontal = 18.dp, vertical = 12.dp)
            )
        }
    }
}
