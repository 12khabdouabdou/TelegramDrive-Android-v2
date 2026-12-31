package com.tgdrive.core.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tgdrive.designsystem.components.MidnightGradientButton
import com.tgdrive.designsystem.components.MidnightSheetHeader
import com.tgdrive.designsystem.components.TgGlass
import com.tgdrive.designsystem.theme.TgShapes
import com.tgdrive.designsystem.theme.TgTypography

val FolderColorPalette: List<Int> = listOf(
    0xFF38BDF8.toInt(),
    0xFF818CF8.toInt(),
    0xFF34D399.toInt(),
    0xFFFBBF24.toInt(),
    0xFFFB7185.toInt(),
    0xFF60A5FA.toInt(),
    0xFFE879F9.toInt(),
    0xFF06B6D4.toInt(),
)

val FolderColorNames: Map<Int, String> = mapOf(
    0xFF38BDF8.toInt() to "Sky blue",
    0xFF818CF8.toInt() to "Indigo",
    0xFF34D399.toInt() to "Emerald",
    0xFFFBBF24.toInt() to "Amber",
    0xFFFB7185.toInt() to "Rose",
    0xFF60A5FA.toInt() to "Blue",
    0xFFE879F9.toInt() to "Fuchsia",
    0xFF06B6D4.toInt() to "Cyan",
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun CreateFolderSheet(
    onDismiss: () -> Unit,
    vm: FolderEditorViewModel = hiltViewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    LaunchedEffect(state.saved) {
        if (state.saved) {
            vm.reset()
            onDismiss()
        }
    }

    ModalBottomSheet(
        onDismissRequest = {
            if (!state.loading) {
                vm.reset()
                onDismiss()
            }
        },
        sheetState = sheetState,
        shape = TgShapes.BottomSheet,
        containerColor = TgGlass.sheetContainerColor,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            MidnightSheetHeader(
                title = stringResource(R.string.folders_new_title),
                icon = Icons.Filled.CreateNewFolder,
            )
            OutlinedTextField(
                value = state.title,
                onValueChange = vm::setTitle,
                label = { Text(stringResource(R.string.folders_name_label)) },
                singleLine = true,
                shape = TgShapes.Large,
                enabled = !state.loading,
                isError = state.error != null,
                supportingText = state.error?.let { { Text(it, color = MaterialTheme.colorScheme.error) } },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(
                    onDone = {
                        if (!state.loading && state.title.isNotBlank()) vm.create()
                    },
                ),
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                text = stringResource(R.string.folders_color_label),
                style = TgTypography.Caption,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                FolderColorPalette.forEach { argb ->
                    val selected = state.color == argb
                    val swatchColor = Color(argb)
                    val colorName = FolderColorNames[argb] ?: "Folder color"
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .semantics { contentDescription = colorName }
                            .selectable(
                                selected = selected,
                                enabled = !state.loading,
                                role = Role.RadioButton,
                                onClick = { vm.setColor(argb) },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .background(swatchColor)
                                .then(
                                    if (selected) {
                                        Modifier.border(
                                            2.5.dp,
                                            MaterialTheme.colorScheme.onSurface,
                                            CircleShape,
                                        )
                                    } else {
                                        Modifier
                                    },
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (selected) {
                                Icon(
                                    imageVector = Icons.Filled.Check,
                                    contentDescription = null,
                                    tint = if (swatchColor.luminance() > 0.55f) Color.Black else Color.White,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = {
                        vm.reset()
                        onDismiss()
                    },
                    enabled = !state.loading,
                    shape = TgShapes.Large,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) { Text(stringResource(R.string.folders_cancel)) }
                MidnightGradientButton(
                    text = stringResource(R.string.folders_create),
                    enabled = !state.loading && state.title.isNotBlank(),
                    loading = state.loading,
                    onClick = vm::create,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}
