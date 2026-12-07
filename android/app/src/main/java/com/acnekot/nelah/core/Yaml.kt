package com.acnekot.nelah.core

import org.snakeyaml.engine.v2.api.Load
import org.snakeyaml.engine.v2.api.LoadSettings

/**
 * 读 YAML。snakeyaml-engine 的读缓冲默认 1024 字符，长配置里 emoji（两个 char 的代理对）
 * 正好落在缓冲边界时会越界报错（2.8–3.0 都有）。把缓冲开到整份文本那么大就不会切到边界。
 */
object Yaml {
    fun load(text: String): Any? {
        val t = text.removePrefix("﻿")
        val s = LoadSettings.builder()
            .setAllowDuplicateKeys(true)
            .setCodePointLimit(64 * 1024 * 1024)
            .setBufferSize(t.length + 16)
            .build()
        return Load(s).loadFromString(t)
    }

    /** 给人看的错误说明：有的异常在 Android 上没有 message */
    fun describe(e: Throwable): String =
        e.message?.lineSequence()?.firstOrNull { it.isNotBlank() }?.trim() ?: (e.cause?.let { describe(it) } ?: e.javaClass.simpleName)
}
