package com.vagi7.rieki

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.vagi7.rieki.ui.RiekiApp
import com.vagi7.rieki.ui.RiekiTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            RiekiTheme {
                RiekiApp()
            }
        }
    }
}
