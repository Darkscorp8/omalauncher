package dev.omalauncher.ui.kit

import android.os.Bundle
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.text.input.TextFieldValue
import dev.omalauncher.InstantActivity
import dev.omalauncher.theme.Palette
import dev.omalauncher.theme.UiLook
import dev.omalauncher.ui.BelowAnchorStart
import dev.omalauncher.ui.Glyph
import dev.omalauncher.ui.Icons
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.Symbol
import dev.omalauncher.ui.TextSize
import dev.omalauncher.R

class KitPreviewActivity : InstantActivity() {
    override fun create(savedInstanceState: Bundle?) {
        runtime.start()
        setInstantContent { KitPreview() }
    }
}

@Composable
private fun KitPreview() {
    val look = UiLook.current
    var switchOn by remember { mutableStateOf(true) }
    var switchUnset by remember { mutableStateOf<Boolean?>(null) }
    var chipOn by remember { mutableStateOf(true) }
    var chipPlain by remember { mutableIntStateOf(0) }
    var segment by remember { mutableIntStateOf(0) }
    var rowSegment by remember { mutableIntStateOf(0) }
    var narrowSegment by remember { mutableIntStateOf(0) }
    var steps by remember { mutableDoubleStateOf(3.0) }
    var level by remember { mutableDoubleStateOf(0.4) }
    var disclosureOpen by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    var sheetOpen by remember { mutableStateOf(false) }
    var confirmOpen by remember { mutableStateOf(false) }
    var dangerOpen by remember { mutableStateOf(false) }
    var inputOpen by remember { mutableStateOf(false) }
    var look0 by remember { mutableStateOf("") }
    var look1 by remember { mutableStateOf("") }
    var look2 by remember { mutableStateOf("") }
    var look3 by remember { mutableStateOf("") }
    var look4 by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var checkboxOn by remember { mutableStateOf(true) }
    val secret = rememberTextFieldState()
    val secretDialog = rememberTextFieldState()
    val secretBare = rememberTextFieldState()
    val menuPosition: PopupPositionProvider = BelowAnchorStart
    val entries =
        listOf(
            MenuEntry.Item("current", {}, current = true),
            MenuEntry.Item("enabled", {}, glyph = Glyph.Check),
            MenuEntry.Item("disabled", {}, enabled = false),
            MenuEntry.Item("with details", {}, sublabel = "details"),
            MenuEntry.Separator,
            MenuEntry.Item("danger", {}, danger = true),
        )
    val sheet =
        listOf(
            SheetItem.Icon(Icons.Edit, "edit", {}),
            SheetItem.Icon(Icons.Close, "close", {}),
            SheetItem.Action("stack", {}, group = "group"),
            SheetItem.Action("opens a page", {}, group = "group", value = "value", opensPage = true),
            SheetItem.Action("maintenance", {}, collapsed = true),
            SheetItem.Action("remove", {}, danger = true),
        )

    Column(
        Modifier
            .fillMaxSize()
            .background(Palette.background)
            .systemBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(look.space(16.dp)),
        verticalArrangement = Arrangement.spacedBy(look.space(20.dp)),
    ) {
        Section("Surface") {
            Surface(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(look.space(12.dp))) { Caption("panel") }
            }
            Surface(Modifier.fillMaxWidth(), kind = SurfaceKind.Dialog) {
                Column(Modifier.padding(look.space(12.dp))) { Caption("dialog") }
            }
        }
        Section("Button") {
            Wrap {
                Button("primary", {}, variant = ButtonVariant.Primary)
                Button("secondary", {}, variant = ButtonVariant.Secondary)
                Button("text", {}, variant = ButtonVariant.Text)
                Button("danger", {}, variant = ButtonVariant.Danger)
                Button("icon", {}, icon = Glyph.Check)
            }
        }
        Section("ButtonRow") {
            ButtonRow {
                Button("one", {})
                Button("two", {})
                Button("three", {}, variant = ButtonVariant.Text)
            }
        }
        Section("PlainButton and BlockButton") {
            Wrap {
                PlainButton("plain accent", {}, tone = TextTone.Accent)
                PlainButton("plain muted", {}, tone = TextTone.Muted)
                PlainButton("plain positive", {}, tone = TextTone.Positive)
            }
            Wrap {
                BlockButton("block outline", {}, variant = ButtonVariant.Primary)
                BlockButton("block filled", {}, variant = ButtonVariant.Positive, filled = true)
            }
        }
        Section("Text") {
            Text("foreground", size = TextSize.Title)
            Text("subtle", tone = TextTone.Subtle)
            Text("muted", tone = TextTone.Muted)
            Text("accent", tone = TextTone.Accent)
            Text("positive", tone = TextTone.Positive)
            Text("warning", tone = TextTone.Warning)
            Text("danger", tone = TextTone.Danger)
            Text("hint", tone = TextTone.Hint)
            Text("bold, 20 sp line height", weight = FontWeight.Bold, lineHeight = 20.sp)
            Frame(Modifier.fillMaxWidth(), line = FrameLine.None, fill = FrameFill.Accent, radius = 8.dp) {
                Text("background on accent", Modifier.padding(8.dp), tone = TextTone.Background)
            }
            Text("/home/me/Notes.md (data, verbatim)", verbatim = true)
            Text(uiString(R.string.files_delete_one, "/home/me/Notes.md"), tone = TextTone.Muted, verbatim = true)
            Text(uiPlural(R.plurals.files_delete_items, 3, 3), tone = TextTone.Muted, verbatim = true)
        }
        Section("Frame") {
            Frame(Modifier.fillMaxWidth()) { Caption("frame outline") }
            Frame(Modifier.fillMaxWidth(), line = FrameLine.None, fill = FrameFill.Surface, radius = 8.dp) { Caption("filled, no outline") }
            Frame(Modifier.fillMaxWidth(), line = FrameLine.Accent, width = 2.dp, fill = FrameFill.Background) { Caption("accent 2 dp, background") }
            Frame(Modifier.fillMaxWidth(), line = FrameLine.Accent, fill = FrameFill.Tint, radius = 8.dp) { Caption("accent tint") }
            Frame(Modifier.fillMaxWidth(), line = FrameLine.Danger, fill = FrameFill.Background, fillAlpha = 0.8f, radius = 16.dp) { Caption("danger, background at 80%") }
            Frame(Modifier.fillMaxWidth(), line = FrameLine.Border, fill = Palette.named("magenta") ?: Palette.accent, radius = 8.dp) {
                Caption("fill from data (a theme colour)")
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Frame(Modifier.size(28.dp), line = FrameLine.None, fill = FrameFill.Danger, shape = FrameShape.Circle) {}
                Frame(Modifier.size(28.dp), line = FrameLine.Accent, fill = FrameFill.Overlay, shape = FrameShape.Circle) {}
            }
        }
        Section("Icon") {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(Icons.Edit, "edit", Modifier.size(20.dp), tone = TextTone.Accent)
                Icon(Icons.Close, "close", Modifier.size(20.dp), tone = TextTone.Danger)
                Icon(Icons.Refresh, "refresh", Modifier.size(20.dp))
                Icon(Icons.Refresh, "refresh", Modifier.size(20.dp), tone = TextTone.Muted)
            }
        }
        Section("ProgressBar") {
            ProgressBar(0.4f)
            ProgressBar(0.4f, track = ProgressTrack.Surface)
            ProgressBar(0.4f, track = ProgressTrack.Border)
        }
        Section("Checkbox") {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Checkbox(checked = checkboxOn, modifier = Modifier.clickable { checkboxOn = !checkboxOn })
                Checkbox(checked = false)
            }
        }
        Section("IconButton") {
            Wrap {
                IconButton(Icons.Edit, "edit", {})
                IconButton(Icons.Close, "close", {}, tone = TextTone.Danger)
            }
        }
        Section("StatusBadge") {
            Wrap {
                StatusBadge("neutral")
                StatusBadge("accent", tone = BadgeTone.Accent)
                StatusBadge("success", tone = BadgeTone.Success)
                StatusBadge("warning", tone = BadgeTone.Warning)
                StatusBadge("danger", tone = BadgeTone.Danger)
            }
            Wrap {
                StatusBadge("outlined", outlined = true)
                StatusBadge("outlined accent", tone = BadgeTone.Accent, outlined = true)
                StatusBadge("outlined warning", tone = BadgeTone.Warning, outlined = true)
            }
        }
        Section("Note") {
            Note("muted note")
            Note("accent note", tone = TextTone.Accent)
            Note("danger note", tone = TextTone.Danger)
        }
        Section("Banner") {
            Banner("accent band")
            Banner("danger band", tone = TextTone.Danger)
        }
        Section("Divider") {
            Divider(Modifier.padding(vertical = 4.dp))
            Row(Modifier.height(24.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("left")
                Divider(Modifier.padding(horizontal = 8.dp), orientation = Orientation.Vertical)
                Text("right")
            }
        }
        Section("Chip") {
            Wrap {
                Chip("selected", selected = true, onClick = {})
                Chip("unselected", selected = false, onClick = {})
                Chip("running", selected = false, onClick = {}, highlighted = true)
                Chip("plain", selected = false, onClick = {}, toggle = false)
                Chip("leading", selected = true, onClick = {}, leading = { Symbol(Glyph.Check, Palette.accent) })
            }
            Wrap {
                Chip("toggle", selected = chipOn, onClick = { chipOn = !chipOn })
                Chip("count $chipPlain", selected = false, onClick = { chipPlain++ }, toggle = false)
            }
            Wrap {
                ActionChip(onClick = {}) { Text("run", tone = TextTone.Accent, size = TextSize.Small) }
                ActionChip(onClick = {}, line = FrameLine.Muted, radius = 0.dp) { Text("muted", tone = TextTone.Muted, size = TextSize.Small) }
                ActionChip(onClick = {}) {
                    Text("mode", tone = TextTone.Accent, size = TextSize.Small)
                    Text("×", tone = TextTone.Muted, size = TextSize.Small)
                }
            }
        }
        Section("Segmented") {
            Segmented(listOf("one", "two", "three"), selected = segment, onSelect = { segment = it })
            Segmented(listOf("external screen", "web and url", "workspaces"), selected = narrowSegment, onSelect = { narrowSegment = it }, modifier = Modifier.width(160.dp))
        }
        Section("Switch") {
            Switch(checked = switchOn, onCheckedChange = { switchOn = it }, onLabel = "on", offLabel = "off")
            Switch(checked = false, onCheckedChange = {}, onLabel = "on", offLabel = "off")
            Switch(checked = switchUnset, onCheckedChange = { switchUnset = it }, onLabel = "on", offLabel = "off")
        }
        Section("Stepper") {
            Stepper(value = steps, range = 0.0..10.0, onChange = { steps = it })
        }
        Section("Slider") {
            Slider(value = level, range = 0.0..1.0, onChange = { level = it })
        }
        Section("Group and rows") {
            Group(card = true, cardPadding = 12.dp) {
                NavRow("card row", onClick = {}, value = "value")
                NavRow("second card row", onClick = {}, chevron = false)
            }
            Group(card = true, cardPadding = 12.dp, onClick = {}) { Caption("tappable card") }
            Group("group with title") {
                SwitchRow("switch row", checked = switchOn, onCheckedChange = { switchOn = it }, onLabel = "on", offLabel = "off", subtitle = "subtitle")
                NavRow("nav row", onClick = {}, value = "value")
                NavRow("nav row without chevron", onClick = {}, chevron = false)
                ValueRow("value row", value = "value", onClick = {})
                StepperRow("stepper row", value = steps, range = 0.0..10.0, onChange = { steps = it })
                SliderRow("slider row", value = level, range = 0.0..1.0, onChange = { level = it }, subtitle = "subtitle", onReset = {})
                PickerRow(
                    "picker row",
                    value = "one",
                    entries = listOf(MenuEntry.Item("one", onClick = {}, current = true), MenuEntry.Item("two", onClick = {})),
                )
                SegmentedRow("segmented row", options = listOf("one", "two"), selected = rowSegment, onSelect = { rowSegment = it })
                InfoRow(
                    "info row",
                    detail = "detail",
                    actions = { Button("action", {}, variant = ButtonVariant.Primary) },
                    content = { StatusBadge("badge", tone = BadgeTone.Warning) },
                )
                InfoRow("info row without actions", detail = "detail", onClick = {})
                DisclosureRow("disclosure row", expanded = disclosureOpen, onToggle = { disclosureOpen = !disclosureOpen }) {
                    Caption("expanded content")
                }
            }
            Group { NavRow("group without title", onClick = {}) }
            Group(card = true, cardPadding = 12.dp, selected = true) { Caption("selected card") }
            Group(card = true, cardPadding = 12.dp, selected = false) { Caption("unselected card") }
        }
        Section("SectionHeader") {
            SectionHeader("section header")
        }
        Section("Menu") {
            Button("open menu", { menuOpen = true }, variant = ButtonVariant.Secondary)
            if (menuOpen) Menu(entries, onDismiss = { menuOpen = false }, position = menuPosition)
            MenuList(entries, onDismiss = {}, rows = MenuRowSize.popup(look))
        }
        Section("ActionSheet") {
            Button("open sheet", { sheetOpen = true }, variant = ButtonVariant.Secondary)
            if (sheetOpen) ActionSheet("title", sheet, onDismiss = { sheetOpen = false }, position = menuPosition, subtitle = "subtitle")
            ActionSheetContent("inline title", sheet, onClose = {})
            InlineActionSheet("inline sheet", sheet, subtitle = "subtitle", onClose = {})
        }
        Section("BottomBar") {
            BottomBar(
                primary = "continue",
                onPrimary = {},
                icons = listOf(BarIcon(Icons.Edit, "edit", {}), BarIcon(Icons.Close, "close", {}, danger = true)),
            )
        }
        Section("TextField and SearchField") {
            TextField(look0, onValueChange = { look0 = it }, placeholder = "look framing", framing = FieldFrame.Look)
            TextField(look1, onValueChange = { look1 = it }, placeholder = "dialog framing", framing = FieldFrame.Dialog)
            TextField(look2, onValueChange = { look2 = it }, placeholder = "bare framing", framing = FieldFrame.Bare)
            TextField(look3, onValueChange = { look3 = it }, framing = FieldFrame.Framed(FrameLine.Muted, FrameFill.Background, radius = 8.dp))
            TextField(look4, onValueChange = { look4 = it }, framing = FieldFrame.Framed(FrameLine.Accent, FrameFill.Background, radius = 8.dp))
            SearchField(query, onChange = { query = it }, onGo = {}, placeholder = "search")
            Field(TextFieldValue(look2), onValueChange = { look2 = it.text }, textStyle = Mono, placeholder = "underline field", framing = FieldFrame.Underline)
            SecureField(secret, placeholder = "password", framing = FieldFrame.Look)
            SecureField(secretDialog, placeholder = "password in a dialog", framing = FieldFrame.Dialog, textSize = TextSize.Large)
            SecureField(secretBare, framing = FieldFrame.Bare)
        }
        Section("Dialogs") {
            Wrap {
                Button("confirm", { confirmOpen = true }, variant = ButtonVariant.Secondary)
                Button("danger confirm", { dangerOpen = true }, variant = ButtonVariant.Danger)
                Button("input", { inputOpen = true }, variant = ButtonVariant.Secondary)
            }
            if (confirmOpen) {
                Confirm("title", "message", onDismiss = { confirmOpen = false }, onConfirm = { confirmOpen = false })
            }
            if (dangerOpen) {
                Confirm("danger title", "message", onDismiss = { dangerOpen = false }, onConfirm = { dangerOpen = false }, danger = true)
            }
            if (inputOpen) {
                Input("input title", onDismiss = { inputOpen = false }, onConfirm = { inputOpen = false }, placeholder = "placeholder", message = "message")
            }
        }
    }
}

@Composable
private fun Section(
    title: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    val look = UiLook.current
    Column(verticalArrangement = Arrangement.spacedBy(look.space(8.dp))) {
        SectionHeader(title)
        content()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Wrap(content: @Composable () -> Unit) {
    val look = UiLook.current
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(look.space(8.dp)),
        verticalArrangement = Arrangement.spacedBy(look.space(8.dp)),
    ) {
        content()
    }
}

@Composable
private fun Caption(text: String) {
    val look = UiLook.current
    BasicText(look.label(text), style = Mono.copy(color = Palette.muted, fontSize = look.textSize(TextSize.Small)))
}
