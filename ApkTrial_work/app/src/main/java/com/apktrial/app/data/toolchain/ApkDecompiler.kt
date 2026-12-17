package com.apktrial.app.data.toolchain

import android.content.Context
import java.io.File

/**
 * Превращает распакованный APK (папка проекта с original/) в smali-исходники.
 * Пункт ТЗ «APK → исходники»: папка smali/ рядом с original/, оригинал не меняется.
 */
object ApkDecompiler {

    /** Уровень API для разбора DEX. Совпадает с android.jar, который используется для сборки. */
    const val API_LEVEL = 34

    /**
     * Возвращает количество созданных папок smali. Бросает исключение, если инструменты
     * не установлены или декомпиляция не удалась; вызывающий код решает, что показать пользователю.
     */
    fun decompile(ctx: Context, projectDir: File): Int {
        if (!ToolchainStore.isInstalled(ctx)) ToolchainStore.install(ctx)
        val original = File(projectDir, "original")
        require(original.isDirectory) { "Нет папки original/ в проекте" }
        ToolchainStore.pipeline(ctx).disassemble(original, projectDir, API_LEVEL) { }
        return projectDir.listFiles()?.count { it.isDirectory && it.name.startsWith("smali") } ?: 0
    }
}
