package app.omnicria

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Color
import app.omnicria.ui.OmniCriaRoot

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Color(0xFFB6C7FF),
                    onPrimary = Color(0xFF17264B),
                    secondary = Color(0xFFB7DCCB),
                    background = Color(0xFF0E1118),
                    surface = Color(0xFF171C26),
                    surfaceVariant = Color(0xFF252C39),
                    error = Color(0xFFFFB4AB),
                )
            ) {
                OmniCriaRoot()
            }
        }
    }
}
