package com.example.foodapp

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.graphics.Color as AndroidColor
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.view.animation.DecelerateInterpolator
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import com.example.foodapp.core.navigation.AppNavHost
import com.example.foodapp.core.navigation.SessionViewModel
import com.example.foodapp.core.ui.theme.FoodAppTheme
import com.example.foodapp.domain.model.UserSessionState
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    private val sessionViewModel: SessionViewModel by viewModels()

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        com.example.foodapp.domain.usecase.SandboxGateway.onWalletReturn(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val splashScreen = installSplashScreen()
        super.onCreate(savedInstanceState)

        // Hold the native dark branded splash ONLY while initial session resolution is in flight
        // (0 ms artificial delay; avoids double splash and white flash on cold/warm start).
        splashScreen.setKeepOnScreenCondition {
            sessionViewModel.sessionState.value is UserSessionState.Initializing
        }

        splashScreen.setOnExitAnimationListener { splashProvider ->
            val scale =
                runCatching {
                        Settings.Global.getFloat(
                            contentResolver,
                            Settings.Global.ANIMATOR_DURATION_SCALE,
                            1f,
                        )
                    }
                    .getOrDefault(1f)
            if (!scale.isFinite() || scale <= 0f) {
                splashProvider.remove()
                return@setOnExitAnimationListener
            }
            val splashView = splashProvider.view
            val fadeOut = ObjectAnimator.ofFloat(splashView, View.ALPHA, 1f, 0f)
            val scaleX = ObjectAnimator.ofFloat(splashView, View.SCALE_X, 1f, 1.04f)
            val scaleY = ObjectAnimator.ofFloat(splashView, View.SCALE_Y, 1f, 1.04f)
            AnimatorSet().apply {
                duration = 200L
                interpolator = DecelerateInterpolator()
                playTogether(fadeOut, scaleX, scaleY)
                addListener(
                    object : AnimatorListenerAdapter() {
                        private var removed = false

                        private fun removeOnce() {
                            if (!removed) {
                                removed = true
                                splashProvider.remove()
                            }
                        }

                        override fun onAnimationEnd(animation: Animator) = removeOnce()

                        override fun onAnimationCancel(animation: Animator) = removeOnce()
                    }
                )
                start()
            }
        }

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
        )
        setContent { FoodAppTheme { AppNavHost(sessionViewModel = sessionViewModel) } }
    }
}
