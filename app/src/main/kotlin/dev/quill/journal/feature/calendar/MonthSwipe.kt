package dev.quill.journal.feature.calendar

import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import java.time.YearMonth

val firstMonth: YearMonth = YearMonth.of(1900, 1)
val lastMonth: YearMonth = YearMonth.of(2100, 12)

@Composable
fun Modifier.monthSwipe(month: YearMonth, navigate: (YearMonth) -> Unit): Modifier {
    val onNavigate by rememberUpdatedState(navigate)
    return pointerInput(month) {
        val threshold = 56.dp.toPx()
        var distance = 0f
        detectHorizontalDragGestures(
            onDragStart = { distance = 0f },
            onHorizontalDrag = { _, delta -> distance += delta },
            onDragEnd = {
                when {
                    distance <= -threshold && month < lastMonth -> onNavigate(month.plusMonths(1))
                    distance >= threshold && month > firstMonth -> onNavigate(month.minusMonths(1))
                }
            },
        )
    }
}
