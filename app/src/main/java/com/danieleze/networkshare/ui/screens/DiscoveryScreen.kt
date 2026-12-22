package com.danieleze.networkshare.ui.screens

import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.*
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.*
import com.danieleze.networkshare.NetworkState
import com.danieleze.networkshare.R
import com.danieleze.networkshare.ui.components.ScrollableListWithDraggableScrollbar
import com.danieleze.networkshare.ui.theme.AppTheme
import com.danieleze.networkshare.ui.theme.NetworkShareTheme
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun DiscoveryScreen(
    modifier: Modifier = Modifier,
    isOn: Boolean,
    isPending: Boolean,
    addresses: String,
    addressesFallback: String,
    useFallbackAddress: Boolean,
    onToggleFallbackAddress: () -> Unit,
    onToggle: (Boolean) -> Unit,
    onReload: () -> Unit,
    onOpenPicker: () -> Unit,
    onNoNetwork: () -> Unit,
    onDismissNetworkDialog: () -> Unit,
    onOpenAllowedNetworks: () -> Unit,
    onOpenBlockedNetworks: () -> Unit,
    onThemeChange: (AppTheme) -> Unit,
    currentTheme: AppTheme,
    isDark: Boolean,
    onOpenUserGuide: () -> Unit,
    networkState: NetworkState,
    isAuthEnabled: Boolean,
    username: String,
    password: String,
    noPaths: Boolean,
    onAuthToggle: (Boolean) -> Unit,
    onUsernameChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onSaveCredentials: () -> Unit,
    onOpenPortDialog: () -> Unit,
) {
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val interactionSource = remember { MutableInteractionSource() }
    var isEditing by remember { mutableStateOf(false) }
    var passwordVisible by remember { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    val focusRequester = remember { FocusRequester() }
    val softwareKeyboardController = LocalSoftwareKeyboardController.current

    var isRefreshing by remember { mutableStateOf(false) }
    val pullRefreshState = rememberPullToRefreshState()

    var originalUsername by remember { mutableStateOf("") }
    var originalPassword by remember { mutableStateOf("") }

    val hasChanged = username != originalUsername ||
            password != originalPassword

    var showMenu by remember { mutableStateOf(false) }
    var themeExpanded by remember { mutableStateOf(false) }
    val themeRotation by animateFloatAsState(
        targetValue = if (themeExpanded) 90f else 0f,
        label = "themeArrow"
    )

    val bgColor = MaterialTheme.colorScheme.background

    Box(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .imePadding()
    ) {

        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawWithContent {
                    drawContent()
                    drawRect(
                        brush = Brush.verticalGradient(
                            colors = listOf(bgColor, bgColor.copy(alpha = 0f)),
                            startY = 0f,
                            endY = 36.dp.toPx()
                        )
                    )
                }
        ) {
            PullToRefreshBox(
                isRefreshing = isRefreshing,
                onRefresh = {
                    isRefreshing = true
                    onReload()
                    scope.launch { delay(1500.milliseconds); isRefreshing = false }
                },
                state = pullRefreshState,
                modifier = Modifier.fillMaxSize(),
                indicator = {
                    PullToRefreshDefaults.Indicator(
                        state = pullRefreshState,
                        isRefreshing = isRefreshing,
                        color = Color(0xFF2BAED5),
                        containerColor = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.align(Alignment.TopCenter)
                    )
                }
            ) {
                Column(
                    modifier = modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(24.dp)
                        .pointerInput(Unit) {
                            detectTapGestures(onTap = {
                                if (isEditing) {
                                    onUsernameChange(originalUsername)
                                    onPasswordChange(originalPassword)
                                    isEditing = false
                                }
                                focusManager.clearFocus()
                            })
                        }
                ) {
                    Spacer(modifier = Modifier.height(24.dp))

                    // ── Header row ────────────────────────────────────────────────
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Network Share",
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontSize = 20.sp
                            )
                            Text(
                                text = "Your phone can be accessed by other devices on the network",
                                fontSize = 14.sp,
                                color = MaterialTheme.colorScheme.onSurface,
                                lineHeight = 18.sp
                            )
                        }
                        Switch(
                            checked = isOn,
                            onCheckedChange = { onToggle(it) },
                            enabled = !isPending,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = if (isDark) Color.Black else Color.White,
                                uncheckedThumbColor = if (isDark) Color.White else Color(0xFF666660),
                                uncheckedTrackColor = if (isDark) Color(0xFF666660) else Color(
                                    0xFFEEF1F3
                                ),
                                uncheckedBorderColor = Color(0xFF666660)
                            )
                        )
                    }

                    // ── Choose paths button ───────────────────────────────────────
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(
                            onClick = onOpenPicker,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Image(
                                    painter = painterResource(id = R.drawable.ic_sp),
                                    contentDescription = null,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "Choose Shared Paths...",
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Normal,
                                    color = Color(0xFF2BAED5)
                                )
                            }
                        }
                    }

                    // ── Address card ──────────────────────────────────────────────

                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Shared Paths Addresses",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(bottom = 8.dp),
                        color = Color.Gray
                    )
                    Surface(
                        tonalElevation = 4.dp,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 142.dp),
                        color = if (isOn && networkState == NetworkState.TRUSTED)
                            MaterialTheme.colorScheme.surfaceVariant
                        else
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 0.dp),
                                horizontalArrangement = Arrangement.End
                            ) {
                                if (isOn && !noPaths && networkState == NetworkState.TRUSTED) {
                                    Text(
                                        text = if (useFallbackAddress) "Use hostname instead?" else "Having trouble connecting?",
                                        fontSize = 11.sp,
                                        color = Color(0xFFFFA000),
                                        textDecoration = TextDecoration.None,
                                        modifier = Modifier
                                            .offset(y = 3.dp)
                                            .padding(end = 20.dp)
                                            .clickable(
                                                interactionSource = interactionSource,
                                                indication = null
                                            ) { onToggleFallbackAddress() }
                                    )
                                }
                            }

                            val addressLines =
                                (if (useFallbackAddress) addressesFallback else addresses)
                                    .split("\n").filter { it.isNotBlank() }

                            val displayLines = if (networkState != NetworkState.TRUSTED) {
                                val grouped = mutableListOf<String>()
                                var count = 0
                                for (line in addressLines) {
                                    if (count >= 2) break
                                    grouped.add(line)
                                    if (line.startsWith("http")) count++
                                }
                                grouped
                            } else addressLines

                            when {
                                !isOn -> {
                                    onDismissNetworkDialog()
                                    Column(
                                        modifier = Modifier
                                            .padding(16.dp)
                                            .graphicsLayer(alpha = 0.5f)
                                    ) {
                                        Text(
                                            text = "NetworkShare is off.\nTurn on the switch to start sharing.",
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 14.sp,
                                            color = Color.Gray
                                        )
                                    }
                                }

                                noPaths -> {
                                    onDismissNetworkDialog()
                                    Column(
                                        modifier = Modifier
                                            .padding(16.dp)
                                            .graphicsLayer(alpha = 0.5f)
                                    ) {
                                        Text(
                                            text = "No folders selected.\nGo to 'Choose Shared Paths' to start.",
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 14.sp,
                                            color = Color.Gray
                                        )
                                    }
                                }

                                isOn && networkState == NetworkState.NO_NETWORK -> {
                                    LaunchedEffect(Unit) { delay(2000L.milliseconds); onNoNetwork() }
                                    Column(
                                        modifier = Modifier
                                            .padding(16.dp)
                                            .graphicsLayer(alpha = 0.5f)
                                    ) {
                                        Text(
                                            text = "No network detected.\nJoin a WiFi or create a Hotspot to start sharing.",
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 14.sp,
                                            color = Color.Gray
                                        )
                                    }
                                }

                                isOn && networkState == NetworkState.TRUSTED -> {
                                    onDismissNetworkDialog()
                                    SelectionContainer {
                                        ScrollableListWithDraggableScrollbar(
                                            state = listState,
                                            coroutineScope = scope,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(
                                                    start = 16.dp,
                                                    end = 16.dp,
                                                    top = 0.dp,
                                                    bottom = 12.dp
                                                )
                                        ) {
                                            itemsIndexed(displayLines) { _, address ->
                                                val isUrl = address.startsWith("http")
                                                Text(
                                                    text = address,
                                                    fontFamily = FontFamily.Monospace,
                                                    fontSize = 14.sp,
                                                    color = if (isUrl) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                                    modifier = Modifier.padding(
                                                        bottom = if (isUrl) 12.dp else 2.dp,
                                                        top = 0.dp
                                                    )
                                                )
                                            }
                                        }
                                    }
                                }

                                else -> {
                                    onDismissNetworkDialog()
                                    Column(
                                        modifier = Modifier
                                            .padding(16.dp)
                                            .graphicsLayer(alpha = 0.5f)
                                    ) {
                                        displayLines.forEach { address ->
                                            val isUrl = address.startsWith("http")
                                            Text(
                                                text = address,
                                                fontFamily = FontFamily.Monospace,
                                                fontSize = 14.sp,
                                                color = Color.Gray,
                                                modifier = Modifier.padding(
                                                    bottom = if (isUrl) 12.dp else 2.dp,
                                                    top = 0.dp
                                                )
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // ── Network Security card ─────────────────────────────────────
                    Spacer(modifier = Modifier.height(24.dp))
                    Text(
                        text = "Network Security",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(bottom = 8.dp),
                        color = Color.Gray
                    )
                    Surface(
                        tonalElevation = 4.dp,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.fillMaxWidth(),
                        color = MaterialTheme.colorScheme.surfaceVariant
                    ) {
                        Column(
                            modifier = Modifier
                                .padding(12.dp)
                                .fillMaxWidth()
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Digest Authentication",
                                        color = MaterialTheme.colorScheme.onSurface,
                                        fontSize = 16.sp
                                    )
                                }
                                Switch(
                                    checked = isAuthEnabled,
                                    onCheckedChange = {
                                        onAuthToggle(it)
                                    },
                                    enabled = true,
                                    colors = SwitchDefaults.colors(
                                        checkedThumbColor = if (isDark) Color.Black else Color.White,
                                        uncheckedThumbColor = if (isDark) Color.White else Color(
                                            0xFF666660
                                        ),
                                        uncheckedTrackColor = if (isDark) Color(0xFF666660) else Color(
                                            0xFFEEF1F3
                                        ),
                                        uncheckedBorderColor = Color(0xFF666660)
                                    )
                                )
                            }

                            AnimatedVisibility(
                                visible = isAuthEnabled,
                                enter = expandVertically() + fadeIn(),
                                exit = shrinkVertically() + fadeOut()
                            ) {
                                Column {
                                    Spacer(modifier = Modifier.height(4.dp))

                                    // Edit / Done / Close button
                                    val isValidHostname = remember(username) {
                                        username.isNotBlank() &&
                                                username.length <= 63 &&
                                                Regex("^[A-Za-z0-9]([A-Za-z0-9-]*[A-Za-z0-9])?$").matches(
                                                    username
                                                )
                                    }
                                    Row(
                                        horizontalArrangement = Arrangement.End,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        TextButton(
                                            onClick = {
                                                if (!isEditing) {
                                                    originalUsername = username
                                                    originalPassword = password
                                                    isEditing = true
                                                } else {
                                                    if (isValidHostname) {
                                                        isEditing = false
                                                        focusManager.clearFocus()
                                                        onSaveCredentials()
                                                    }
                                                    // invalid: do nothing — stay in editing mode, red warning stays visible
                                                }
                                            },
                                            contentPadding = PaddingValues(
                                                horizontal = 8.dp,
                                                vertical = 4.dp
                                            )
                                        ) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                val label =
                                                    if (isEditing && hasChanged) "Done" else if (isEditing) "Close" else "Edit"
                                                Text(
                                                    text = label,
                                                    style = MaterialTheme.typography.labelLarge,
                                                    color = Color(0xFF2BAED5)
                                                )
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Icon(
                                                    painter = painterResource(
                                                        id = if (isEditing && hasChanged) R.drawable.baseline_check
                                                        else if (isEditing) R.drawable.baseline_close
                                                        else R.drawable.baseline_edit
                                                    ),
                                                    contentDescription = if (isEditing) "Save" else "Edit",
                                                    modifier = Modifier.size(if (isEditing) 16.dp else 24.dp),
                                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }
                                    }

                                    Spacer(modifier = Modifier.height(4.dp))

                                    LaunchedEffect(isEditing) {
                                        if (isEditing) {
                                            focusRequester.requestFocus(); softwareKeyboardController?.show()
                                        }
                                    }

                                    // Username row
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(
                                            text = "Username",
                                            color = Color(0xFF2BAED5),
                                            fontSize = 16.sp,
                                            modifier = Modifier.width(90.dp)
                                        )
                                        BasicTextField(
                                            value = username,
                                            onValueChange = { onUsernameChange(it) },
                                            enabled = isEditing,
                                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                            keyboardActions = KeyboardActions(onDone = {
                                                if (isValidHostname) {
                                                    isEditing = false
                                                    focusManager.clearFocus()
                                                    onSaveCredentials()
                                                }
                                            }),
                                            textStyle = LocalTextStyle.current.copy(
                                                fontSize = 16.sp,
                                                color = MaterialTheme.colorScheme.onSurface
                                            ),
                                            cursorBrush = SolidColor(Color(0xFF2BAED5)),
                                            singleLine = true,
                                            modifier = Modifier
                                                .weight(1f)
                                                .focusRequester(focusRequester)
                                        )
                                        Spacer(modifier = Modifier.width(24.dp))
                                    }
                                    HorizontalDivider(
                                        modifier = Modifier
                                            .offset(y = 4.dp)
                                            .padding(start = 90.dp, end = 16.dp, top = 8.dp),
                                        thickness = if (isValidHostname) 0.5.dp else 1.dp,
                                        color = if (isValidHostname) Color.Gray.copy(alpha = 0.3f) else Color(
                                            0xFFE53935
                                        )
                                    )
                                    if (!isValidHostname && username.isNotEmpty()) {
                                        Text(
                                            text = "No spaces or symbols allowed",
                                            color = Color(0xFFE53935),
                                            fontSize = 12.sp,
                                            modifier = Modifier.padding(
                                                start = 90.dp,
                                                end = 16.dp,
                                                top = 4.dp
                                            )
                                        )
                                    }

                                    Spacer(modifier = Modifier.height(16.dp))

                                    // Password row
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(bottom = 8.dp)
                                    ) {
                                        Text(
                                            text = "Password",
                                            color = Color(0xFF2BAED5),
                                            fontSize = 16.sp,
                                            modifier = Modifier.width(90.dp)
                                        )
                                        BasicTextField(
                                            value = password,
                                            onValueChange = { onPasswordChange(it) },
                                            enabled = isEditing,
                                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                            keyboardActions = KeyboardActions(onDone = {
                                                if (isValidHostname) {
                                                    isEditing = false
                                                    focusManager.clearFocus()
                                                    onSaveCredentials()
                                                }
                                            }),
                                            textStyle = LocalTextStyle.current.copy(
                                                fontSize = 16.sp,
                                                color = MaterialTheme.colorScheme.onSurface
                                            ),
                                            cursorBrush = SolidColor(Color(0xFF2BAED5)),
                                            singleLine = true,
                                            visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                                            modifier = Modifier.weight(1f)
                                        )
                                        Box(
                                            modifier = Modifier
                                                .padding(start = 8.dp)
                                                .pointerInput(Unit) {
                                                    detectTapGestures(onPress = {
                                                        passwordVisible =
                                                            true; tryAwaitRelease(); passwordVisible =
                                                        false
                                                    })
                                                }
                                        ) {
                                            Icon(
                                                painter = painterResource(
                                                    id = if (passwordVisible) R.drawable.baseline_visibility else R.drawable.baseline_visibility_off
                                                ),
                                                contentDescription = "Reveal password",
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // ── Manage Networks card ──────────────────────────────────────
                    Spacer(modifier = Modifier.height(24.dp))
                    Text(
                        text = "Manage Networks",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(bottom = 8.dp),
                        color = Color.Gray
                    )
                    Surface(
                        tonalElevation = 4.dp,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.fillMaxWidth(),
                        color = MaterialTheme.colorScheme.surfaceVariant
                    ) {
                        Column(
                            modifier = Modifier
                                .padding(16.dp)
                                .fillMaxWidth()
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = ripple(color = Color.DarkGray),
                                        onClick = onOpenAllowedNetworks
                                    )
                            ) {
                                Image(
                                    painter = painterResource(id = R.drawable.ic_allowed_wifi),
                                    contentDescription = "Allowed networks icon",
                                    alpha = if (isDark) 0.85f else 1.0f,
                                    modifier = Modifier.size(28.dp)
                                )
                                Spacer(modifier = Modifier.width(16.dp))
                                Text(
                                    text = "Allowed Networks",
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontSize = 16.sp
                                )
                            }
                            HorizontalDivider(
                                modifier = Modifier
                                    .offset(y = 4.dp)
                                    .padding(start = 45.dp, end = 8.dp, top = 8.dp),
                                thickness = 0.5.dp,
                                color = Color.Gray.copy(alpha = 0.2f)
                            )
                            Spacer(modifier = Modifier.height(16.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = ripple(color = Color.DarkGray),
                                        onClick = onOpenBlockedNetworks
                                    )
                            ) {
                                Image(
                                    painter = painterResource(id = R.drawable.ic_blocked_wifi),
                                    contentDescription = "Blocked networks icon",
                                    alpha = if (isDark) 0.85f else 1.0f,
                                    modifier = Modifier.size(28.dp)
                                )
                                Spacer(modifier = Modifier.width(16.dp))
                                Text(
                                    text = "Blocked Networks",
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontSize = 16.sp
                                )
                            }
                        }
                    }
                }
            }
        }

        // ── Hamburger menu ────────────────────────────────────────────────
        Box(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(8.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(38.dp)
                    .clip(androidx.compose.foundation.shape.CircleShape)
                    .background(
                        color = MaterialTheme.colorScheme.background,
                        shape = androidx.compose.foundation.shape.CircleShape
                    )
            ) {
                IconButton(onClick = { showMenu = true }, modifier = Modifier.size(38.dp)) {
                    Icon(
                        painter = painterResource(id = R.drawable.baseline_dehaze),
                        contentDescription = "Menu",
                        tint = Color(0xFF666660),
                        modifier = Modifier.size(22.dp)
                    )
                }
            }

            DropdownMenu(
                expanded = showMenu,
                onDismissRequest = { showMenu = false },
                modifier = Modifier.background(color = MaterialTheme.colorScheme.surfaceVariant)
            ) {
                DropdownMenuItem(
                    text = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                painter = painterResource(id = R.drawable.baseline_guide),
                                contentDescription = null,
                                tint = Color(0xFF2BAED5),
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = "User Guide",
                                fontSize = 15.sp,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    },
                    onClick = { showMenu = false; onOpenUserGuide() }
                )
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 12.dp),
                    thickness = 0.5.dp,
                    color = Color.Gray.copy(alpha = 0.2f)
                )
                DropdownMenuItem(
                    text = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                painter = painterResource(id = R.drawable.baseline_color_lens),
                                contentDescription = null,
                                tint = Color(0xFF2BAED5),
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = "Appearance",
                                fontSize = 15.sp,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f)
                            )
                            Icon(
                                painter = painterResource(id = R.drawable.baseline_chevron_right),
                                contentDescription = null,
                                tint = Color.Gray,
                                modifier = Modifier
                                    .size(18.dp)
                                    .graphicsLayer { rotationZ = themeRotation }
                            )
                        }
                    },
                    onClick = { themeExpanded = !themeExpanded }
                )
                AnimatedVisibility(
                    visible = themeExpanded,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut()
                ) {
                    Column {
                        listOf(
                            Triple(AppTheme.LIGHT, "Light", R.drawable.baseline_light_mode),
                            Triple(AppTheme.DARK, "Dark", R.drawable.baseline_dark_mode),
                            Triple(
                                AppTheme.SYSTEM,
                                "System",
                                R.drawable.baseline_system_mode
                            )
                        ).forEach { (theme, label, icon) ->
                            val isSelected = currentTheme == theme
                            DropdownMenuItem(
                                text = {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(start = 32.dp)
                                    ) {
                                        Icon(
                                            painter = painterResource(id = icon),
                                            contentDescription = null,
                                            tint = if (isSelected) Color(0xFF2BAED5) else Color.Gray,
                                            modifier = Modifier.size(20.dp)
                                        )
                                        Spacer(modifier = Modifier.width(12.dp))
                                        Text(
                                            text = label,
                                            fontSize = 15.sp,
                                            color = if (isSelected) Color(0xFF2BAED5) else MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.weight(1f)
                                        )
                                        if (isSelected) Icon(
                                            painter = painterResource(id = R.drawable.baseline_check),
                                            contentDescription = null,
                                            tint = Color(0xFF2BAED5),
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                },
                                onClick = {
                                    onThemeChange(theme); showMenu = false; themeExpanded =
                                    false
                                }
                            )
                        }
                    }
                }
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 12.dp),
                    thickness = 0.5.dp,
                    color = Color.Gray.copy(alpha = 0.2f)
                )
                DropdownMenuItem(
                    text = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                painter = painterResource(id = R.drawable.baseline_lan),
                                contentDescription = null,
                                tint = Color(0xFF2BAED5),
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = "Set Port",
                                fontSize = 15.sp,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    },
                    onClick = { showMenu = false; themeExpanded = false; onOpenPortDialog() }
                )
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
fun PreviewDiscoveryScreen() {
    NetworkShareTheme {
        DiscoveryScreen(
            isOn = true,
            isPending = false,
            addresses = "Downloads:\nhttp://192.168.1.5:8080/Downloads\n\nPictures:\nhttp://192.168.1.5:8080/Pictures",
            addressesFallback = "Downloads:\nhttp://pixel-6:8080/Downloads\n\nPictures:\nhttp://pixel-6:8080/Pictures",
            onToggle = {},
            onReload = {},
            onOpenPicker = {},
            onNoNetwork = {},
            onDismissNetworkDialog = {},
            onOpenAllowedNetworks = {},
            onOpenBlockedNetworks = {},
            onThemeChange = {},
            currentTheme = AppTheme.SYSTEM,
            isDark = false,
            onOpenUserGuide = {},
            networkState = NetworkState.TRUSTED,
            isAuthEnabled = true,
            username = "SM-M115F",
            password = "password",
            noPaths = false,
            onAuthToggle = {},
            onUsernameChange = {},
            onPasswordChange = {},
            onSaveCredentials = {},
            onOpenPortDialog = {},
            useFallbackAddress = false,
            onToggleFallbackAddress = {}
        )
    }
}
