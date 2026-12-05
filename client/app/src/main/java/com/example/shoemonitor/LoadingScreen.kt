package com.example.shoemonitor

import android.app.Activity
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.example.shoemonitor.ui.theme.ShoeMonitorTheme

/** Shown at startup: the icon, the name of the app and a progress indicator. */
@Composable
fun LoadingScreen(modifier: Modifier = Modifier) {
    LightSystemBarIcons()

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colorResource(R.color.splash_background)),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Image(
            painter = painterResource(R.drawable.ic_launcher_foreground),
            contentDescription = null,
            modifier = Modifier.size(220.dp),
        )
        Text(
            stringResource(R.string.app_name),
            style = MaterialTheme.typography.headlineMedium,
            color = Color.White,
        )
        Spacer(modifier = Modifier.height(32.dp))
        CircularProgressIndicator(color = Color.White)
    }
}

/** Keeps the status and navigation bar icons readable on the dark background. */
@Composable
private fun LightSystemBarIcons() {
    val view = LocalView.current
    // There is no activity in previews
    val window = (view.context as? Activity)?.window ?: return
    DisposableEffect(window, view) {
        val controller = WindowCompat.getInsetsController(window, view)
        val wereStatusIconsDark = controller.isAppearanceLightStatusBars
        val wereNavigationIconsDark = controller.isAppearanceLightNavigationBars
        controller.isAppearanceLightStatusBars = false
        controller.isAppearanceLightNavigationBars = false
        onDispose {
            controller.isAppearanceLightStatusBars = wereStatusIconsDark
            controller.isAppearanceLightNavigationBars = wereNavigationIconsDark
        }
    }
}

@Preview(widthDp = 360, heightDp = 640)
@Composable
private fun LoadingScreenPreview() {
    ShoeMonitorTheme {
        LoadingScreen()
    }
}
