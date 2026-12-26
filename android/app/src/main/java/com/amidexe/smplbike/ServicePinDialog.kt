package com.amidexe.smplbike

import android.app.KeyguardManager
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp

internal enum class ServicePinAction { Open, Change, New }

@Composable
internal fun ServicePinDialog(
    action: ServicePinAction,
    check: (String) -> Boolean,
    dismiss: () -> Unit,
    recover: () -> Unit,
    confirm: (String) -> Unit,
) = key(action) {
    val context = LocalContext.current
    val recoveryTitle = t(R.string.service_pin_recover)
    var pin by remember { mutableStateOf("") }
    var repeated by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<Int?>(null) }
    var authentication by remember { mutableStateOf<CancellationSignal?>(null) }
    DisposableEffect(Unit) {
        onDispose { authentication?.cancel() }
    }

    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(t(if (action == ServicePinAction.New) R.string.service_pin_new else R.string.service_pin_prompt)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PinField(t(R.string.service_pin_label), pin) { pin = it; error = null }
                if (action == ServicePinAction.New) {
                    PinField(t(R.string.service_pin_repeat), repeated) { repeated = it; error = null }
                } else {
                    TextButton(enabled = authentication == null, onClick = {
                        val keyguard = context.getSystemService(KeyguardManager::class.java)
                        if (keyguard?.isDeviceSecure != true) {
                            error = R.string.service_pin_screen_lock
                            return@TextButton
                        }
                        val signal = CancellationSignal()
                        authentication = signal
                        BiometricPrompt.Builder(context)
                            .setTitle(recoveryTitle)
                            .setAllowedAuthenticators(BiometricManager.Authenticators.DEVICE_CREDENTIAL)
                            .build()
                            .authenticate(signal, context.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                                    authentication = null
                                    if (result.authenticationType ==
                                        BiometricPrompt.AUTHENTICATION_RESULT_TYPE_DEVICE_CREDENTIAL
                                    ) recover()
                                }

                                override fun onAuthenticationError(code: Int, message: CharSequence) {
                                    authentication = null
                                    if (code != BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED &&
                                        code != BiometricPrompt.BIOMETRIC_ERROR_CANCELED
                                    ) error = R.string.service_pin_recovery_failed
                                }
                            })
                    }) { Text(t(R.string.service_pin_forgot)) }
                }
                error?.let { Text(t(it), color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            Button(
                enabled = pin.length == 4 && (action != ServicePinAction.New || repeated.length == 4),
                onClick = {
                    when {
                        action == ServicePinAction.New && pin != repeated -> error = R.string.service_pin_mismatch
                        action != ServicePinAction.New && !check(pin) -> {
                            error = R.string.service_pin_wrong
                            pin = ""
                        }
                        else -> confirm(pin)
                    }
                },
            ) { Text(t(if (action == ServicePinAction.New) R.string.save_on_phone else R.string.service_pin_confirm)) }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text(t(R.string.cancel)) } },
    )
}

@Composable
private fun PinField(label: String, value: String, change: (String) -> Unit) {
    OutlinedTextField(
        value, { change(it.filter { c -> c in '0'..'9' }.take(4)) },
        label = { Text(label) }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
        visualTransformation = PasswordVisualTransformation(),
    )
}
