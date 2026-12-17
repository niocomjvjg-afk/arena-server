package com.apktrial.app.data.toolchain

import android.content.Context
import java.io.File


object ApkDecompiler {


    const val API_LEVEL = 34


    fun decompile(ctx: Context, projectDir: File): Int {
        if (!ToolchainStore.isInstalled(ctx)) ToolchainStore.install(ctx)
        val original = File(projectDir, "original")
        require(original.isDirectory) { "Нет папки original/ в проекте" }
        ToolchainStore.pipeline(ctx).disassemble(original, projectDir, API_LEVEL) { }
        return projectDir.listFiles()?.count { it.isDirectory && it.name.startsWith("smali") } ?: 0
    }
}
