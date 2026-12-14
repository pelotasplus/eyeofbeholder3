package dev.pelotasplus.eob3.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import dev.pelotasplus.eob3.engine.host.Session

data class TouchAction(val label: String, val biosKey: Int)

object TouchKeyLayout {
    val movementRows: List<List<TouchAction>> = listOf(
        listOf(
            TouchAction("TL", 0x4700),
            TouchAction("^", 0x4800),
            TouchAction("TR", 0x4900),
        ),
        listOf(
            TouchAction("<", 0x4B00),
            TouchAction("v", 0x5000),
            TouchAction(">", 0x4D00),
        ),
    )

    val utilityRow: List<TouchAction> = listOf(
        TouchAction("Camp", 0x2E63),
        TouchAction("Esc", 0x011B),
    )
}

@Composable
fun TouchControls(
    session: Session,
    muted: Boolean,
    onToggleMute: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        for (row in TouchKeyLayout.movementRows) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (action in row) {
                    PadButton(label = action.label) { session.key(action.biosKey) }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (action in TouchKeyLayout.utilityRow) {
                PadButton(label = action.label) { session.key(action.biosKey) }
            }
            PadButton(label = if (muted) "Unmute" else "Mute", onClick = onToggleMute)
        }
    }
}

@Composable
private fun PadButton(label: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(width = 52.dp, height = 40.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(Color(0x99222222))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = label, color = Color.White)
    }
}
