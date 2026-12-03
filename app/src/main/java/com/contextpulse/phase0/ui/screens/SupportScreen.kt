package com.contextpulse.phase0.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.SupportAgent
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.contextpulse.phase0.system.SupportEmailSender
import com.contextpulse.phase0.system.SupportRequest
import com.contextpulse.phase0.system.SupportSendResult
import com.contextpulse.phase0.ui.components.contextPulseLazyScrollbar
import com.contextpulse.phase0.ui.theme.LocalContextPulseTheme
import com.example.R
import kotlinx.coroutines.launch

private val SUPPORT_CATEGORIES = listOf(
    "General Question",
    "Bug Report",
    "Feature Request",
    "Hardware & Triggers",
    "Privacy & Security"
)

private const val SEND_COOLDOWN_MS = 10_000L

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SupportSubScreen(
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val theme = LocalContextPulseTheme.current
    val listState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()

    var selectedCategory by rememberSaveable { mutableStateOf(SUPPORT_CATEGORIES.first()) }
    var subject by rememberSaveable { mutableStateOf("") }
    var message by rememberSaveable { mutableStateOf("") }
    var contactName by rememberSaveable { mutableStateOf("") }
    var contactEmail by rememberSaveable { mutableStateOf("") }
    var includeDeviceInfo by rememberSaveable { mutableStateOf(true) }

    var isSending by remember { mutableStateOf(false) }
    var sentSuccessfully by rememberSaveable { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var lastSentTimestamp by rememberSaveable { mutableStateOf(0L) }

    val isEmailValid = remember(contactEmail) {
        SupportEmailSender.isValidOptionalEmail(contactEmail)
    }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = theme.primary,
        unfocusedBorderColor = theme.border,
        focusedLabelColor = theme.primary,
        unfocusedLabelColor = theme.textSecondary,
        focusedTextColor = theme.textPrimary,
        unfocusedTextColor = theme.textPrimary,
        cursorColor = theme.primary,
        errorBorderColor = Color(0xFFEF4444),
        errorLabelColor = Color(0xFFEF4444)
    )

    SettingsSubPageContainer(
        category = stringResource(R.string.support_page_category),
        title = stringResource(R.string.support_page_title),
        onBack = onBack
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 860.dp)
                .imePadding()
                .contextPulseLazyScrollbar(listState)
                .padding(horizontal = 20.dp),
            contentPadding = PaddingValues(top = 6.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            if (sentSuccessfully) {
                item {
                    Card(
                        shape = RoundedCornerShape(22.dp),
                        colors = CardDefaults.cardColors(containerColor = theme.surface),
                        border = BorderStroke(1.dp, theme.primary.copy(alpha = 0.4f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(64.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFF10B981).copy(alpha = 0.16f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CheckCircle,
                                    contentDescription = "Support message sent",
                                    tint = Color(0xFF10B981),
                                    modifier = Modifier.size(36.dp)
                                )
                            }

                            Text(
                                text = stringResource(R.string.support_sent_title),
                                fontSize = 22.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = theme.textPrimary,
                                textAlign = TextAlign.Center
                            )

                            Text(
                                text = stringResource(R.string.support_sent_subtitle),
                                fontSize = 14.sp,
                                color = theme.textSecondary,
                                textAlign = TextAlign.Center,
                                lineHeight = 20.sp
                            )

                            Spacer(modifier = Modifier.height(6.dp))

                            Button(
                                onClick = {
                                    sentSuccessfully = false
                                    subject = ""
                                    message = ""
                                    errorMessage = null
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(50.dp)
                                    .testTag("support_send_another_button"),
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = theme.primary,
                                    contentColor = theme.onPrimary
                                )
                            ) {
                                Text(
                                    text = stringResource(R.string.support_send_another),
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp
                                )
                            }
                        }
                    }
                }
            } else {
                // Hero Card
                item {
                    Card(
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(containerColor = theme.surface),
                        border = BorderStroke(1.dp, theme.border),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(18.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(theme.primary.copy(alpha = 0.16f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.SupportAgent,
                                    contentDescription = "Support",
                                    tint = theme.primary,
                                    modifier = Modifier.size(26.dp)
                                )
                            }

                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.support_hero_title),
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = theme.textPrimary
                                )
                                Text(
                                    text = stringResource(R.string.support_hero_subtitle),
                                    fontSize = 12.5.sp,
                                    color = theme.textSecondary,
                                    lineHeight = 18.sp
                                )
                            }
                        }
                    }
                }

                // Error Banner
                item {
                    AnimatedVisibility(
                        visible = errorMessage != null,
                        enter = fadeIn(),
                        exit = fadeOut()
                    ) {
                        errorMessage?.let { err ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(Color(0x1AEF4444))
                                    .border(1.dp, Color(0x55EF4444), RoundedCornerShape(14.dp))
                                    .padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.ErrorOutline,
                                    contentDescription = "Error",
                                    tint = Color(0xFFEF4444),
                                    modifier = Modifier.size(20.dp)
                                )
                                Text(
                                    text = err,
                                    fontSize = 13.sp,
                                    color = Color(0xFFEF4444),
                                    fontWeight = FontWeight.Medium,
                                    lineHeight = 18.sp
                                )
                            }
                        }
                    }
                }

                // Topic & Message Card
                item {
                    Card(
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(containerColor = theme.surface),
                        border = BorderStroke(1.dp, theme.border),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Text(
                                text = "HOW CAN WE HELP?",
                                color = theme.accent,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 1.sp
                            )

                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                SUPPORT_CATEGORIES.forEach { category ->
                                    val isSelected = selectedCategory == category
                                    Box(
                                        modifier = Modifier
                                            .heightIn(min = 38.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(if (isSelected) theme.primary else theme.background)
                                            .border(
                                                width = 1.dp,
                                                color = if (isSelected) theme.primary else theme.border,
                                                shape = RoundedCornerShape(12.dp)
                                            )
                                            .clickable(enabled = !isSending) { selectedCategory = category }
                                            .padding(horizontal = 12.dp, vertical = 8.dp)
                                            .testTag("support_category_${category.lowercase().replace(" ", "_")}"),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = category,
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (isSelected) theme.onPrimary else theme.textSecondary
                                        )
                                    }
                                }
                            }

                            OutlinedTextField(
                                value = subject,
                                onValueChange = {
                                    if (it.length <= SupportEmailSender.MAX_SUBJECT_LENGTH) {
                                        subject = it
                                    }
                                },
                                label = { Text("Subject (Optional)") },
                                placeholder = { Text("Brief summary of your question or issue") },
                                singleLine = true,
                                enabled = !isSending,
                                keyboardOptions = KeyboardOptions(
                                    capitalization = KeyboardCapitalization.Sentences
                                ),
                                colors = fieldColors,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("support_subject_input")
                            )

                            OutlinedTextField(
                                value = message,
                                onValueChange = {
                                    if (it.length <= SupportEmailSender.MAX_MESSAGE_LENGTH) {
                                        message = it
                                        if (errorMessage != null) errorMessage = null
                                    }
                                },
                                label = { Text("Message *") },
                                placeholder = { Text("Tell us what happened or what you'd like help with…") },
                                minLines = 5,
                                maxLines = 10,
                                enabled = !isSending,
                                keyboardOptions = KeyboardOptions(
                                    capitalization = KeyboardCapitalization.Sentences
                                ),
                                supportingText = {
                                    Text(
                                        text = "${message.length} / ${SupportEmailSender.MAX_MESSAGE_LENGTH}",
                                        fontSize = 11.sp,
                                        color = theme.textSecondary,
                                        modifier = Modifier.fillMaxWidth(),
                                        textAlign = TextAlign.End
                                    )
                                },
                                colors = fieldColors,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("support_message_input")
                            )
                        }
                    }
                }

                // Optional Contact Information Card
                item {
                    Card(
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(containerColor = theme.surface),
                        border = BorderStroke(1.dp, theme.border),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = "YOUR CONTACT INFORMATION (OPTIONAL)",
                                    color = theme.accent,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 1.sp
                                )
                                Text(
                                    text = "Include your details only if you would like us to follow up with you.",
                                    fontSize = 12.sp,
                                    color = theme.textSecondary
                                )
                            }

                            OutlinedTextField(
                                value = contactName,
                                onValueChange = {
                                    if (it.length <= SupportEmailSender.MAX_NAME_LENGTH) {
                                        contactName = it
                                    }
                                },
                                label = { Text("Your Name (Optional)") },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Outlined.Person,
                                        contentDescription = null,
                                        tint = theme.textSecondary
                                    )
                                },
                                singleLine = true,
                                enabled = !isSending,
                                keyboardOptions = KeyboardOptions(
                                    capitalization = KeyboardCapitalization.Words
                                ),
                                colors = fieldColors,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("support_name_input")
                            )

                            OutlinedTextField(
                                value = contactEmail,
                                onValueChange = {
                                    if (it.length <= SupportEmailSender.MAX_EMAIL_LENGTH) {
                                        contactEmail = it
                                        if (errorMessage != null) errorMessage = null
                                    }
                                },
                                label = { Text("Your Email Address (Optional)") },
                                placeholder = { Text("you@example.com") },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Outlined.Email,
                                        contentDescription = null,
                                        tint = theme.textSecondary
                                    )
                                },
                                singleLine = true,
                                enabled = !isSending,
                                isError = !isEmailValid,
                                supportingText = {
                                    if (!isEmailValid) {
                                        Text(
                                            text = "Enter a valid email address or leave blank",
                                            color = Color(0xFFEF4444)
                                        )
                                    }
                                },
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Email
                                ),
                                colors = fieldColors,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("support_email_input")
                            )
                        }
                    }
                }

                // Device Diagnostics Opt-in Card
                item {
                    Card(
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(containerColor = theme.surface),
                        border = BorderStroke(1.dp, theme.border),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Devices,
                                contentDescription = null,
                                tint = theme.primary,
                                modifier = Modifier.size(22.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Include device & app version info",
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = theme.textPrimary
                                )
                                Text(
                                    text = "Shares Android version and phone model to help troubleshoot faster",
                                    fontSize = 11.5.sp,
                                    color = theme.textSecondary,
                                    lineHeight = 16.sp
                                )
                            }
                            Switch(
                                checked = includeDeviceInfo,
                                onCheckedChange = { includeDeviceInfo = it },
                                enabled = !isSending,
                                modifier = Modifier.testTag("support_device_info_switch"),
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = theme.onPrimary,
                                    checkedTrackColor = theme.primary
                                )
                            )
                        }
                    }
                }

                // Send Button
                item {
                    val canSubmit = !isSending && message.isNotBlank() && isEmailValid
                    Button(
                        onClick = {
                            val now = System.currentTimeMillis()
                            if (now - lastSentTimestamp < SEND_COOLDOWN_MS) {
                                errorMessage = "Please wait a few seconds before sending another message."
                                return@Button
                            }
                            errorMessage = null
                            isSending = true
                            coroutineScope.launch {
                                val result = SupportEmailSender.sendSupportEmail(
                                    context = context,
                                    request = SupportRequest(
                                        category = selectedCategory,
                                        subject = subject,
                                        message = message,
                                        contactName = contactName,
                                        contactEmail = contactEmail,
                                        includeDeviceInfo = includeDeviceInfo
                                    )
                                )
                                isSending = false
                                when (result) {
                                    is SupportSendResult.Success -> {
                                        lastSentTimestamp = System.currentTimeMillis()
                                        sentSuccessfully = true
                                    }
                                    is SupportSendResult.Error -> {
                                        errorMessage = result.userMessage
                                    }
                                }
                            }
                        },
                        enabled = canSubmit,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(54.dp)
                            .testTag("support_send_button"),
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = theme.primary,
                            contentColor = theme.onPrimary,
                            disabledContainerColor = theme.primary.copy(alpha = 0.35f),
                            disabledContentColor = theme.onPrimary.copy(alpha = 0.7f)
                        )
                    ) {
                        if (isSending) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                color = theme.onPrimary,
                                strokeWidth = 2.5.dp
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = stringResource(R.string.support_sending_label),
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp
                            )
                        } else {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.Send,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = stringResource(R.string.support_send_button),
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp
                            )
                        }
                    }
                }
            }
        }
    }
}
