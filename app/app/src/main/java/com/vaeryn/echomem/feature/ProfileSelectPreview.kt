package com.vaeryn.echomem.feature

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.vaeryn.echomem.data.Profile


@Preview(showBackground = true, showSystemUi = false)
@Composable
fun ProfileSelect_Preview() {
    ProfileSelect(
        profiles = listOf(Profile("a", "Test One"), Profile("b", "Test two")),
        selected = "a",
    )
}