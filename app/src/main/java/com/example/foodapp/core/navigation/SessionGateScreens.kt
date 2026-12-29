package com.example.foodapp.core.navigation

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.foodapp.R
import com.example.foodapp.core.ui.components.FoodAppBanner
import com.example.foodapp.core.ui.components.FoodAppPrimaryButton
import com.example.foodapp.core.ui.motion.FoodAppMotionDurations
import com.example.foodapp.core.ui.motion.FoodAppMotionEasings
import com.example.foodapp.core.ui.motion.LocalFoodAppMotion
import com.example.foodapp.core.ui.toMessageResId
import com.example.foodapp.domain.model.AuthError

/**
 * Lightweight startup / session-gate screen displaying the Love Food brand emblem with a subtle
 * Draw-phase entrance (`scale 0.92f -> 1f` + `alpha 0f -> 1f` over `250 ms`).
 *
 * Strictly zero artificial startup delay: unmounts immediately as soon as [AppNavHost] resolves the
 * active session state, and snaps immediately to `1f` when motion is disabled.
 */
@Composable
fun SessionLoadingScreen(messageResId: Int, modifier: Modifier = Modifier) {
    val motionConfig = LocalFoodAppMotion.current
    var entered by remember { mutableStateOf(!motionConfig.isMotionEnabled) }
    LaunchedEffect(motionConfig.isMotionEnabled) { entered = true }

    val brandEntrance =
        animateFloatAsState(
            targetValue = if (entered || !motionConfig.isMotionEnabled) 1f else 0f,
            animationSpec =
                motionConfig.tweenSpec(
                    durationMillis = FoodAppMotionDurations.CONTENT_TRANSITION_MS,
                    easing = FoodAppMotionEasings.EmphasizedDecelerate,
                ),
            label = "splash_brand_entrance",
        )

    Column(
        modifier =
            modifier
                .fillMaxSize()
                .background(colorResource(R.color.black2))
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(24.dp)
                .testTag("session_loading_screen"),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier =
                Modifier.testTag("splash_brand_logo_container").graphicsLayer {
                    val p = brandEntrance.value
                    val scale = 0.92f + 0.08f * p
                    scaleX = scale
                    scaleY = scale
                    alpha = p.coerceIn(0f, 1f)
                },
        ) {
            Surface(
                shape = CircleShape,
                color = colorResource(R.color.black3),
                border = BorderStroke(2.dp, colorResource(R.color.green).copy(alpha = 0.65f)),
                modifier = Modifier.size(84.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Image(
                        painter = painterResource(R.drawable.ic_brand_logo),
                        contentDescription = stringResource(R.string.app_name),
                        modifier = Modifier.size(54.dp),
                    )
                }
            }
            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = stringResource(R.string.app_name),
                color = Color.White,
                fontSize = 24.sp,
                fontWeight = FontWeight.ExtraBold,
                textAlign = TextAlign.Center,
            )
            Text(
                text = stringResource(R.string.splash_brand_tagline),
                color = colorResource(R.color.orange),
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 4.dp),
            )
        }

        Spacer(modifier = Modifier.height(28.dp))
        CircularProgressIndicator(
            color = colorResource(R.color.green),
            strokeWidth = 3.dp,
            modifier = Modifier.size(30.dp),
        )
        Text(
            text = stringResource(messageResId),
            color = Color.White.copy(alpha = 0.85f),
            fontSize = 14.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 14.dp),
        )
    }
}

@Composable
fun RoleVerificationErrorScreen(
    email: String,
    error: AuthError,
    isBusy: Boolean,
    onRetry: () -> Unit,
    onSignOut: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier =
            modifier
                .fillMaxSize()
                .background(colorResource(R.color.black2))
                .statusBarsPadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(24.dp)
                .testTag("role_verification_error_screen"),
        verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = stringResource(R.string.session_role_error_title),
            color = Color.White,
            fontSize = 19.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
        )
        Text(
            text = email,
            color = colorResource(R.color.green),
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
        )
        Text(
            text = stringResource(R.string.session_role_error_desc),
            color = Color.White.copy(alpha = 0.8f),
            fontSize = 14.sp,
            textAlign = TextAlign.Center,
        )
        FoodAppBanner(message = stringResource(error.toMessageResId()), isError = true)
        FoodAppPrimaryButton(
            text = stringResource(R.string.action_retry),
            onClick = onRetry,
            isLoading = isBusy,
            modifier = Modifier.testTag("role_error_retry_button"),
        )
        FoodAppPrimaryButton(
            text = stringResource(R.string.auth_action_sign_out),
            onClick = onSignOut,
            enabled = !isBusy,
            containerColor = colorResource(R.color.orange),
            contentColor = Color.Black,
            modifier = Modifier.testTag("role_error_sign_out_button"),
        )
    }
}
