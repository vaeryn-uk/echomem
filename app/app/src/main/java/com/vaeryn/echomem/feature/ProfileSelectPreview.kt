package com.vaeryn.echomem.feature

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.vaeryn.echomem.data.Profile


@Preview(showBackground = true, showSystemUi = false)
@Composable
fun ProfileSelect_Preview() {
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center
    ) {
        ProfileSelect(
            profiles = listOf(Profile("a", "Test One"), Profile("b", "Test two")),
            selected = "a",
        )
    }
}