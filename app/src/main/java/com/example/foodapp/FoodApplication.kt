package com.example.foodapp

import android.app.Activity
import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import androidx.core.content.ContextCompat
import com.example.foodapp.domain.repository.FoodRepository
import com.example.foodapp.domain.session.UserSessionManager
import com.example.foodapp.domain.usecase.BestSellingSyncCoordinator
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

@HiltAndroidApp
class FoodApplication : Application() {

    @Inject lateinit var foodRepository: FoodRepository
    @Inject lateinit var userSessionManager: UserSessionManager
    @Inject lateinit var bestSellingSyncCoordinator: BestSellingSyncCoordinator

    private var startedActivityCount: Int = 0
    private var hasEnteredBackground: Boolean = false

    override fun onCreate() {
        super.onCreate()
        bestSellingSyncCoordinator.startLifecycleObserver()
        registerTimeChangeReceiver()
        registerActivityLifecycleCallbacks(
            object : ActivityLifecycleCallbacks {
                override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) =
                    Unit

                override fun onActivityStarted(activity: Activity) {
                    val wasZero = startedActivityCount == 0
                    startedActivityCount++
                    if (wasZero && hasEnteredBackground) {
                        hasEnteredBackground = false
                        foodRepository.onAppForegrounded()
                        userSessionManager.onAppForegrounded()
                        bestSellingSyncCoordinator.onAppForegrounded()
                    }
                }

                override fun onActivityResumed(activity: Activity) = Unit

                override fun onActivityPaused(activity: Activity) = Unit

                override fun onActivityStopped(activity: Activity) {
                    startedActivityCount = (startedActivityCount - 1).coerceAtLeast(0)
                    if (startedActivityCount == 0 && !activity.isChangingConfigurations) {
                        hasEnteredBackground = true
                        foodRepository.onAppBackgrounded()
                    }
                }

                override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) =
                    Unit

                override fun onActivityDestroyed(activity: Activity) = Unit
            }
        )
    }

    private fun registerTimeChangeReceiver() {
        val filter =
            IntentFilter().apply {
                addAction(Intent.ACTION_TIME_CHANGED)
                addAction(Intent.ACTION_DATE_CHANGED)
                addAction(Intent.ACTION_TIMEZONE_CHANGED)
            }
        ContextCompat.registerReceiver(
            this,
            object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    foodRepository.onSystemTimeChanged()
                }
            },
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }
}
