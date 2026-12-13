package xyz.jeng.jengtube.ui.account

import xyz.jeng.jengtube.i18n.tr

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import xyz.jeng.jengtube.account.AccountState
import xyz.jeng.jengtube.appContainer

/** Centered "Sign in with Google" message for screens that need the account. */
@Composable
fun SignInPrompt(title: String, body: String, modifier: Modifier = Modifier.fillMaxSize()) {
    val account = LocalContext.current.appContainer.account
    val state by account.state.collectAsStateWithLifecycle()
    Column(
        modifier.padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Text(
            body,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 8.dp, bottom = 20.dp),
        )
        if (state is AccountState.Working) {
            CircularProgressIndicator()
        } else {
            Button(onClick = account::signIn) { Text(tr("Sign in with Google")) }
        }
    }
    AccountErrorDialog()
}

/** Shows why sign-in failed (e.g. the Google Cloud setup is missing). */
@Composable
fun AccountErrorDialog() {
    val account = LocalContext.current.appContainer.account
    val state by account.state.collectAsStateWithLifecycle()
    val failed = state as? AccountState.Failed ?: return
    AlertDialog(
        onDismissRequest = account::dismissError,
        title = { Text(tr("Couldn't sign in")) },
        text = { Text(failed.message) },
        confirmButton = { TextButton(onClick = account::dismissError) { Text(tr("OK")) } },
    )
}

/** Runs [action] if signed in; otherwise starts sign-in and explains why. */
@Composable
fun rememberRequireSignIn(): (String, () -> Unit) -> Unit {
    val context = LocalContext.current
    val account = context.appContainer.account
    return { what, action ->
        if (account.isSignedIn) {
            action()
        } else {
            Toast.makeText(context, tr("Sign in with Google to %s", tr(what)), Toast.LENGTH_SHORT).show()
            account.signIn()
        }
    }
}
