package com.vitalab.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import com.vitalab.app.navigation.LabRoot
import com.vitalab.app.ui.theme.VitaLabTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            VitaLabTheme {
                // Fondo y color de texto del tema para todo lo que cuelga de aquí (el login no está dentro de ningún Scaffold).
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    LabRoot()
                }
            }
        }
    }
}
