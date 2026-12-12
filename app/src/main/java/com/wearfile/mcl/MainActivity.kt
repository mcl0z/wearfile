package com.wearfile.mcl

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.wear.compose.navigation.rememberSwipeDismissableNavController
import com.wearfile.mcl.i18n.AppLanguage
import com.wearfile.mcl.ui.navigation.AppNavGraph

class MainActivity : ComponentActivity() {

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguage.apply(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            com.wearfile.mcl.ui.theme.WearFileTheme {
                val navController = rememberSwipeDismissableNavController()
                AppNavGraph(navController = navController)
            }
        }
    }
}
