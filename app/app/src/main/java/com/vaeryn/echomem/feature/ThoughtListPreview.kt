package com.vaeryn.echomem.feature

import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.vaeryn.echomem.data.Thought
import java.time.LocalDate

@Composable
@Preview(showBackground = true)
fun ThoughtList_Preview() {
    Column(
        verticalArrangement = Arrangement.Center,
        modifier = Modifier.fillMaxSize()
    ) {
        ThoughtList(
            thoughts = listOf(
                Thought(
                    thought = "wash car 1 as we're going to see family next weekend",
                    isTodo = true,
                    dueDate = LocalDate.now().plusDays(3),
                ),
                Thought(
                    thought = "wash car 2 as we're going to see family next weekend",
                    isTodo = true,
                    dueDate = LocalDate.now().plusDays(-5),
                ),
                Thought(
                    thought = "wash car 3 as we're going to see family next weekend",
                    isTodo = true,
                    dueDate = LocalDate.now().plusDays(0),
                ),
                Thought(
                    thought = "long test thought".repeat(200),
                    isTodo = true,
                    dueDate = LocalDate.now().plusDays(0),
                ),
                Thought(thought = "get shopping in for boys night", title="Go shopping", isTodo = true),
                Thought(thought = "get shopping in for boys night", title="Go shopping", isTodo = false),
            )
        )
    }
}
