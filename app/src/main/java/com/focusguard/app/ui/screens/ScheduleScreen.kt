package com.focusguard.app.ui.screens

import com.focusguard.app.ui.components.LocalBottomBarSpace
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.focusguard.app.data.ScheduleMath
import com.focusguard.app.data.db.ScheduleEntity
import com.focusguard.app.data.repo.FocusRepository
import com.focusguard.app.ui.components.CreamButton
import com.focusguard.app.ui.components.FgCard
import com.focusguard.app.ui.components.GlowBackground
import com.focusguard.app.ui.components.PageHeader
import com.focusguard.app.ui.components.Pill
import com.focusguard.app.ui.formatMinuteOfDay
import com.focusguard.app.ui.formatStartsIn
import com.focusguard.app.ui.theme.Fg
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class ScheduleViewModel @Inject constructor(private val repo: FocusRepository) : ViewModel() {
    val schedules = repo.scheduleList.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val distractingCount = repo.apps.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    fun save(s: ScheduleEntity) = viewModelScope.launch { repo.saveSchedule(s) }
    fun delete(id: Long) = viewModelScope.launch { repo.deleteSchedule(id) }
}

private val suggestions = listOf(
    ScheduleEntity(name = "Morning Study", daysMask = ScheduleMath.WEEKDAYS, startMinute = 6 * 60, endMinute = 8 * 60),
    ScheduleEntity(name = "Deep Work", daysMask = ScheduleMath.WEEKDAYS, startMinute = 9 * 60, endMinute = 12 * 60),
    ScheduleEntity(name = "Evening Study", daysMask = ScheduleMath.ALL_DAYS, startMinute = 18 * 60, endMinute = 20 * 60),
    ScheduleEntity(name = "Bedtime", daysMask = ScheduleMath.ALL_DAYS, startMinute = 22 * 60 + 30, endMinute = 7 * 60),
)

@Composable
fun ScheduleScreen(vm: ScheduleViewModel) {
    val schedules by vm.schedules.collectAsStateWithLifecycle()
    val apps by vm.distractingCount.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<ScheduleEntity?>(null) }

    GlowBackground {
        LazyColumn(
            Modifier.fillMaxSize().statusBarsPadding(),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = LocalBottomBarSpace.current + 76.dp), // + the Add button
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                PageHeader("Focus Schedules")
                Text(
                    if (apps.isEmpty()) "Add distracting apps in Blocks; they'll be blocked while a schedule is active."
                    else "While a schedule is active, your ${apps.size} distracting app(s) are blocked.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            items(schedules, key = { it.id }) { s ->
                val active = ScheduleMath.isActive(s)
                FgCard(onClick = { editing = s }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(scheduleEmoji(s.startMinute), fontSize = 30.sp)
                        Spacer(Modifier.width(12.dp))
                        Text(s.name, style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Medium), modifier = Modifier.weight(1f))
                        Switch(
                            s.enabled, { vm.save(s.copy(enabled = it)) },
                            colors = SwitchDefaults.colors(checkedTrackColor = Fg.Accent, checkedThumbColor = Fg.OnAccent),
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val status = when {
                            !s.enabled -> "Off"
                            active -> "Active now"
                            else -> ScheduleMath.minutesUntilStart(s)?.let(::formatStartsIn) ?: "No days"
                        }
                        Pill(status, textColor = if (active) Fg.Accent else Fg.Text)
                        Spacer(Modifier.width(12.dp))
                        Text(
                            "${formatMinuteOfDay(s.startMinute)} - ${formatMinuteOfDay(s.endMinute)} · ${ScheduleMath.daysLabel(s.daysMask)}",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
            item {
                Text("Suggested schedule", style = MaterialTheme.typography.bodyLarge.copy(color = Fg.TextDim), modifier = Modifier.padding(top = 14.dp, start = 4.dp))
            }
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(suggestions.filter { sug -> schedules.none { it.name == sug.name } }) { sug ->
                        FgCard(Modifier.width(300.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(sug.name, style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Medium))
                                    Text(
                                        "${formatMinuteOfDay(sug.startMinute)} - ${formatMinuteOfDay(sug.endMinute)}\n${ScheduleMath.daysLabel(sug.daysMask)}",
                                        style = MaterialTheme.typography.bodyMedium,
                                        modifier = Modifier.padding(top = 6.dp),
                                    )
                                }
                                Box(
                                    Modifier.size(56.dp).clip(CircleShape).background(Fg.Cream).clickable { vm.save(sug) },
                                    contentAlignment = Alignment.Center,
                                ) { Icon(Icons.Rounded.Add, "Add", tint = Fg.OnCream) }
                            }
                        }
                    }
                }
            }
        }
        CreamButton(
            "Create Schedule",
            onClick = { editing = ScheduleEntity(name = "", daysMask = ScheduleMath.WEEKDAYS, startMinute = 9 * 60, endMinute = 17 * 60) },
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = LocalBottomBarSpace.current),
        )
    }

    editing?.let { s ->
        ScheduleEditorSheet(
            initial = s,
            onDismiss = { editing = null },
            onSave = { vm.save(it); editing = null },
            onDelete = if (s.id != 0L) ({ vm.delete(s.id); editing = null }) else null,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ScheduleEditorSheet(initial: ScheduleEntity, onDismiss: () -> Unit, onSave: (ScheduleEntity) -> Unit, onDelete: (() -> Unit)?) {
    var name by remember { mutableStateOf(initial.name) }
    var days by remember { mutableIntStateOf(initial.daysMask) }
    var start by remember { mutableIntStateOf(initial.startMinute) }
    var end by remember { mutableIntStateOf(initial.endMinute) }
    var picking by remember { mutableStateOf<String?>(null) } // "start" | "end"

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Fg.Card) {
        Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 32.dp)) {
            Text(if (initial.id == 0L) "New schedule" else "Edit schedule", style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(18.dp))
            OutlinedTextField(
                name, { name = it },
                label = { Text("Name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.medium,
                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Fg.Accent, focusedLabelColor = Fg.Accent, cursorColor = Fg.Accent),
            )
            Spacer(Modifier.height(20.dp))
            Text("Days", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                listOf("M", "T", "W", "T", "F", "S", "S").forEachIndexed { i, d ->
                    val on = ScheduleMath.isDayOn(days, i)
                    Box(
                        Modifier.size(42.dp).clip(CircleShape).background(if (on) Fg.Accent else Fg.CardHigh)
                            .clickable { days = days xor (1 shl i) },
                        contentAlignment = Alignment.Center,
                    ) { Text(d, color = if (on) Fg.OnAccent else Fg.Text, fontWeight = FontWeight.Bold) }
                }
            }
            Spacer(Modifier.height(20.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TimeBox("Starts", start, Modifier.weight(1f)) { picking = "start" }
                TimeBox("Ends", end, Modifier.weight(1f)) { picking = "end" }
            }
            if (end <= start) {
                Text("Ends the next day", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp))
            }
            Spacer(Modifier.height(26.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (onDelete != null) {
                    TextButton(onClick = onDelete) { Text("Delete", color = Fg.Red, fontSize = 16.sp) }
                }
                Spacer(Modifier.weight(1f))
                CreamButton(
                    "Save",
                    enabled = name.isNotBlank() && days != 0 && start != end,
                    onClick = { onSave(initial.copy(name = name.trim(), daysMask = days, startMinute = start, endMinute = end)) },
                )
            }
        }
    }

    picking?.let { which ->
        val initialMinute = if (which == "start") start else end
        val state = rememberTimePickerState(initialMinute / 60, initialMinute % 60, is24Hour = false)
        AlertDialog(
            onDismissRequest = { picking = null },
            containerColor = Fg.Card,
            confirmButton = {
                TextButton(onClick = {
                    val m = state.hour * 60 + state.minute
                    if (which == "start") start = m else end = m
                    picking = null
                }) { Text("OK", color = Fg.Accent) }
            },
            dismissButton = { TextButton(onClick = { picking = null }) { Text("Cancel", color = Fg.TextDim) } },
            text = {
                TimePicker(
                    state,
                    colors = TimePickerDefaults.colors(
                        clockDialColor = Fg.CardHigh,
                        selectorColor = Fg.Accent,
                        timeSelectorSelectedContainerColor = Fg.Accent,
                        timeSelectorSelectedContentColor = Fg.OnAccent,
                        periodSelectorSelectedContainerColor = Fg.Accent,
                        periodSelectorSelectedContentColor = Fg.OnAccent,
                    ),
                )
            },
        )
    }
}

@Composable
private fun TimeBox(label: String, minute: Int, modifier: Modifier, onClick: () -> Unit) {
    Column(modifier.clip(MaterialTheme.shapes.medium).background(Fg.CardHigh).clickable(onClick = onClick).padding(16.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Text(formatMinuteOfDay(minute), style = MaterialTheme.typography.titleLarge)
    }
}
