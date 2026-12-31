package com.dylnezx.matcha.animator

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import com.dylnezx.matcha.animator.ui.theme.MatchaTheme
import com.dylnezx.matcha.animator.navigation.MatchaNavGraph

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        
        val app = application as MatchaApplication
        val repository = app.repository
        
        setContent {
            MatchaTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    MatchaNavGraph(repository)
                }
            }
        }
    }
}
