package dev.pelotasplus.eob3.android

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import dev.pelotasplus.eob3.app.App
import dev.pelotasplus.eob3.app.SavePersistence

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SavePersistence.init(filesDir)
        setContent {
            App(showTouchControls = true)
        }
    }
}
