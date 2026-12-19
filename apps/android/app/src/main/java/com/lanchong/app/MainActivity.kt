package com.lanchong.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.lanchong.app.ui.LanChongApp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        // 主题防锁死：上次启动未确认（疑似主题渲染崩溃）则先回退浅色再渲染；
        // 再挂未捕获异常兜底，任何崩溃都先把主题重置浅色，下次必能进。
        com.lanchong.app.data.SettingsStore.beginLaunchGuard(this)
        val prevHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            com.lanchong.app.data.SettingsStore.resetThemeOnCrash(applicationContext)
            prevHandler?.uncaughtException(thread, error)
        }
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(
                colorScheme = lightColorScheme(
                    primary = Color(0xFF3482FF),
                    background = Color(0xFFF2F2F5),
                    surface = Color.White
                )
            ) {
                Surface(Modifier.fillMaxSize(), color = Color(0xFFF2F2F5)) {
                    LanChongApp()
                }
            }
        }
    }
}
