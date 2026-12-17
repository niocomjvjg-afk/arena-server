package com.apktrial.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Простая разметка ответов: блоки кода, заголовки, списки, **жирный**. */
@Composable
internal fun ChatMarkdown(text: String, color: Color) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        text.split("```").forEachIndexed { index, part ->
            if (index % 2 == 1) {
                // Первая строка блока: название языка.
                val code = part.substringAfter('\n', part).trimEnd()
                Text(
                    code, color = color, fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 18.sp, softWrap = false,
                    modifier = Modifier.fillMaxWidth()
                        .background(Color.Black.copy(alpha = .22f), RoundedCornerShape(10.dp))
                        .horizontalScroll(rememberScrollState())
                        .padding(10.dp)
                )
            } else if (part.isNotBlank()) {
                part.trim('\n').lines().forEach { raw ->
                    val line = raw.trimEnd()
                    val heading = line.startsWith("#")
                    val shown = when {
                        heading -> line.trimStart('#').trim()
                        line.trimStart().startsWith("- ") || line.trimStart().startsWith("* ") -> "•  " + line.trimStart().drop(2)
                        else -> line
                    }
                    Text(
                        bold(shown), color = color,
                        fontSize = if (heading) 16.sp else 14.sp, lineHeight = 21.sp,
                        fontWeight = if (heading) FontWeight.Bold else FontWeight.Normal
                    )
                }
            }
        }
    }
}

private fun bold(line: String): AnnotatedString = buildAnnotatedString {
    val parts = line.split("**")
    // Непарные звёздочки оставляем как есть.
    if (parts.size % 2 == 0) append(line)
    else parts.forEachIndexed { i, p ->
        if (i % 2 == 1) withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(p) } else append(p)
    }
}
