// CopyText.kt — text on every screen can be held, selected and copied (D202).  Each screen is one selection area (Navigation.kt).
//
// A pop-up is a window of its own, and selecting across two windows makes Android close the app.  So every pop-up starts its own area:
// the app uses the ones below, never Material's directly (CopyTextTest checks that).  Buttons and chips leave their words out: holding
// one is a press.
package com.ratchetwrench.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SheetState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.PopupProperties
import androidx.compose.material3.AlertDialog as M3AlertDialog
import androidx.compose.material3.AssistChip as M3AssistChip
import androidx.compose.material3.Button as M3Button
import androidx.compose.material3.DatePickerDialog as M3DatePickerDialog
import androidx.compose.material3.DropdownMenu as M3DropdownMenu
import androidx.compose.material3.FilterChip as M3FilterChip
import androidx.compose.material3.ModalBottomSheet as M3ModalBottomSheet
import androidx.compose.material3.OutlinedButton as M3OutlinedButton
import androidx.compose.material3.TextButton as M3TextButton

/** Words that belong to something to press. */
@Composable
fun NoCopy(content: @Composable () -> Unit) = DisableSelection(content)

@Composable
fun AlertDialog(onDismissRequest: () -> Unit, confirmButton: @Composable () -> Unit, modifier: Modifier = Modifier, dismissButton: (@Composable () -> Unit)? = null,
                title: (@Composable () -> Unit)? = null, text: (@Composable () -> Unit)? = null, properties: DialogProperties = DialogProperties()) =
    M3AlertDialog(onDismissRequest, { NoCopy(confirmButton) }, modifier, dismissButton?.let { { NoCopy(it) } }, title = title?.let { { NoCopy(it) } },
        text = text?.let { { SelectionContainer { it() } } }, properties = properties)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModalBottomSheet(onDismissRequest: () -> Unit, modifier: Modifier = Modifier, sheetState: SheetState = rememberModalBottomSheetState(), content: @Composable ColumnScope.() -> Unit) =
    M3ModalBottomSheet(onDismissRequest, modifier, sheetState) { SelectionContainer { Column { content() } } }

@Composable
fun DropdownMenu(expanded: Boolean, onDismissRequest: () -> Unit, modifier: Modifier = Modifier, properties: PopupProperties = PopupProperties(focusable = true),
                 content: @Composable ColumnScope.() -> Unit) =
    M3DropdownMenu(expanded, onDismissRequest, modifier, properties = properties) { NoCopy { content() } }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DatePickerDialog(onDismissRequest: () -> Unit, confirmButton: @Composable () -> Unit, dismissButton: @Composable () -> Unit, content: @Composable ColumnScope.() -> Unit) =
    M3DatePickerDialog(onDismissRequest, { NoCopy(confirmButton) }, dismissButton = { NoCopy(dismissButton) }) { NoCopy { content() } }

@Composable
fun TextButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, colors: ButtonColors = ButtonDefaults.textButtonColors(),
               contentPadding: PaddingValues = ButtonDefaults.TextButtonContentPadding, content: @Composable RowScope.() -> Unit) =
    M3TextButton(onClick, modifier, enabled, colors = colors, contentPadding = contentPadding) { NoCopy { content() } }

@Composable
fun Button(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, shape: Shape = ButtonDefaults.shape, colors: ButtonColors = ButtonDefaults.buttonColors(),
           contentPadding: PaddingValues = ButtonDefaults.ContentPadding, content: @Composable RowScope.() -> Unit) =
    M3Button(onClick, modifier, enabled, shape, colors, contentPadding = contentPadding) { NoCopy { content() } }

@Composable
fun OutlinedButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, shape: Shape = ButtonDefaults.outlinedShape,
                   colors: ButtonColors = ButtonDefaults.outlinedButtonColors(), border: BorderStroke? = ButtonDefaults.outlinedButtonBorder(enabled),
                   contentPadding: PaddingValues = ButtonDefaults.ContentPadding, content: @Composable RowScope.() -> Unit) =
    M3OutlinedButton(onClick, modifier, enabled, shape, colors, border = border, contentPadding = contentPadding) { NoCopy { content() } }

@Composable
fun FilterChip(selected: Boolean, onClick: () -> Unit, label: @Composable () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, leadingIcon: (@Composable () -> Unit)? = null) =
    M3FilterChip(selected, onClick, { NoCopy(label) }, modifier, enabled, leadingIcon)

@Composable
fun AssistChip(onClick: () -> Unit, label: @Composable () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, leadingIcon: (@Composable () -> Unit)? = null,
               trailingIcon: (@Composable () -> Unit)? = null) =
    M3AssistChip(onClick, { NoCopy(label) }, modifier, enabled, leadingIcon, trailingIcon)
