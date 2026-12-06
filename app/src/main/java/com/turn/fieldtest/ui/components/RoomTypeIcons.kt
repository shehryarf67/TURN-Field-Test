package com.turn.fieldtest.ui.components

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.turn.fieldtest.core.RoomType

/** The one icon used for each kind of room, everywhere a room or place is shown. */
fun RoomType.icon(): ImageVector = when (this) {
    RoomType.BEDROOM -> Icons.Outlined.Bed
    RoomType.WASHROOM -> Icons.Outlined.Wc
    RoomType.KITCHEN -> Icons.Outlined.Kitchen
    RoomType.LOUNGE -> Icons.Outlined.Weekend
    RoomType.DINING -> Icons.Outlined.Restaurant
    RoomType.STORE -> Icons.Outlined.Inventory2
    RoomType.HALLWAY -> Icons.Outlined.MeetingRoom
    RoomType.STAIRS -> Icons.Outlined.Stairs
    RoomType.LIFT -> Icons.Outlined.Elevator
    RoomType.OFFICE -> Icons.Outlined.Work
    RoomType.CLASSROOM -> Icons.Outlined.School
    RoomType.LAB -> Icons.Outlined.Science
    RoomType.OTHER -> Icons.Outlined.Place
}

/** A scrollable row of room types, each with its icon; [selected] is highlighted. */
@Composable
fun RoomTypeChips(selected: RoomType?, onPick: (RoomType) -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        RoomType.choices.forEach { type ->
            FilterChip(selected == type, { onPick(type) }, label = { Text(type.label) },
                leadingIcon = { Icon(type.icon(), contentDescription = null, modifier = Modifier.size(18.dp)) })
        }
    }
}
