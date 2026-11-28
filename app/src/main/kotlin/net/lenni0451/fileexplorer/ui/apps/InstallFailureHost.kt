package net.lenni0451.fileexplorer.ui.apps

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import net.lenni0451.fileexplorer.R
import net.lenni0451.fileexplorer.data.ApkInstaller

/** Why an installation failed, in the words of Android: too long for a toast, and worth copying. */
@Composable
fun InstallFailureHost(installer: ApkInstaller) {
    val failure by installer.failure.collectAsStateWithLifecycle()
    failure?.let {
        AlertDialog(
            onDismissRequest = installer::dismissFailure,
            title = { Text(stringResource(R.string.apps_install_failed, it.name)) },
            text = {
                SelectionContainer(Modifier.verticalScroll(rememberScrollState())) { Text(it.message) }
            },
            confirmButton = { TextButton(onClick = installer::dismissFailure) { Text(stringResource(R.string.action_close)) } },
        )
    }
}
