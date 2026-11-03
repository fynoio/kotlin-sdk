package io.fyno.inapp.compose

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.fyno.inapp.core.FynoInApp
import io.fyno.inapp.model.InAppState
import io.fyno.inapp.model.ReadFilter
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check

/**
 * All / Unread tabs plus a tag chooser.
 *
 * All / Unread are applied locally to loaded messages, so switching them is
 * instant and never refetches. The tag chooser is a server-side filter: picking
 * a tag refetches page 1 for that tag, and All / Unread then apply within it.
 */
@Composable
fun FynoFilterTabs(
    client: FynoInApp,
    state: InAppState,
    modifier: Modifier = Modifier,
) {
    val selectedTag = state.tagFilter
    val selectedIndex = if (state.readFilter == ReadFilter.Unread) 1 else 0

    Column(modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TabRow(selectedTabIndex = selectedIndex, modifier = Modifier.weight(1f)) {
                Tab(
                    selected = selectedIndex == 0,
                    onClick = { client.setReadFilter(ReadFilter.All) },
                    text = { Text("All") },
                )
                Tab(
                    selected = selectedIndex == 1,
                    onClick = { client.setReadFilter(ReadFilter.Unread) },
                    text = {
                        Text(
                            if (state.unreadCount > 0) "Unread (${state.unreadCount})"
                            else "Unread"
                        )
                    },
                )
            }
            TagChooser(
                tags = state.availableTags,
                selected = selectedTag,
                onSelect = { tag -> client.setTagFilter(tag) },
            )
        }

        if (state.readFilter == ReadFilter.Unread) {
            Text(
                "Unread is filtered from loaded messages — scroll to load more",
                Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}

/** Dropdown of tags found in loaded messages, with a "clear" entry. */
@Composable
private fun TagChooser(
    tags: List<String>,
    selected: String?,
    onSelect: (String?) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }

    Box {
        TextButton(
            onClick = { expanded = true },
            enabled = tags.isNotEmpty(),
            modifier = Modifier.heightIn(min = 48.dp),
        ) {
            Text(
                when {
                    tags.isEmpty() -> "No tags"
                    selected != null -> selected
                    else -> "Tag"
                },
                maxLines = 1,
            )
            Icon(
                Icons.Filled.ArrowDropDown,
                contentDescription = "Choose a tag",
                modifier = Modifier.size(20.dp),
            )
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            if (selected != null) {
                DropdownMenuItem(
                    text = { Text("Clear tag filter") },
                    onClick = { expanded = false; onSelect(null) },
                )
                HorizontalDivider()
            }
            tags.forEach { tag ->
                DropdownMenuItem(
                    text = { Text(tag) },
                    trailingIcon = {
                        if (tag == selected) Icon(Icons.Filled.Check, "Selected")
                    },
                    onClick = { expanded = false; onSelect(tag) },
                )
            }
        }
    }
}
