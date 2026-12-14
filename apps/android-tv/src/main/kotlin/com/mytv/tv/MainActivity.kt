package com.mytv.tv

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import com.mytv.tv.ui.AppShell
import com.mytv.ui.theme.MyTvColors
import com.mytv.ui.theme.MyTvTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MyTvTheme {
                AppShell(modifier = Modifier.fillMaxSize().background(MyTvColors.background))
            }
        }
    }
}
