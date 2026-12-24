package dev.inkframe

import android.content.Context
import android.graphics.Color
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import dev.inkframe.ReaderStyle.dp
import dev.inkframe.ReaderStyle.pressable
import dev.inkframe.ReaderStyle.surface
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder

/**
 * Mandatory first-launch native Auth Gate:
 * Email+Password Sign In, Create Account (strong password policy), and TOTP 2FA verification.
 * Zero fake auto-login; stores rotated sessions in AndroidKeyStore AES-256-GCM.
 */
internal class AuthGateView(
    context: Context,
    private val serverUri: URI,
    private val onAuthenticated: (AuthSession) -> Unit,
) : ScrollView(context) {
    private var mode = "login" // login | signup | 2fa
    private var challengeToken = ""
    private var errorText = ""
    private var busy = false

    private val card = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(context.dp(22), context.dp(24), context.dp(22), context.dp(22))
        background = context.surface(HomeStyle.surface, 20)
    }

    init {
        isFillViewport = true
        setBackgroundColor(HomeStyle.background)
        val wrap = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(context.dp(20), context.dp(32), context.dp(20), context.dp(32))
            addView(card, LinearLayout.LayoutParams(-1, -2))
        }
        addView(wrap)
        render()
    }

    private fun styledInput(hintText: String, password: Boolean = false, email: Boolean = false): EditText = EditText(context).apply {
        hint = hintText
        setTextColor(HomeStyle.ink)
        setHintTextColor(HomeStyle.muted)
        setPadding(context.dp(14), context.dp(12), context.dp(14), context.dp(12))
        background = context.surface(HomeStyle.background, 12)
        inputType = when {
            password -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            email -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
            else -> InputType.TYPE_CLASS_TEXT
        }
    }

    private fun render() {
        card.removeAllViews()
        card.addView(context.homeText("INKFRAME", 11f, HomeStyle.accent, "sans-serif-black").apply {
            letterSpacing = 0.14f
        })
        card.addView(
            context.homeText(
                when (mode) {
                    "signup" -> "Create your account"
                    "2fa" -> "Two-factor verification"
                    else -> "Welcome back"
                },
                24f,
                HomeStyle.ink,
                "sans-serif-black",
            ),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(6) },
        )
        card.addView(
            context.homeText(
                when (mode) {
                    "signup" -> "Encrypted sessions, PBKDF2-310k password hashing & optional TOTP 2FA."
                    "2fa" -> "Enter the 6-digit code from your authenticator app or a recovery code."
                    else -> "Sign in with your email (or @handle) and password to open your library."
                },
                13.5f,
                HomeStyle.muted,
            ),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(6); bottomMargin = context.dp(14) },
        )

        if (mode != "2fa") {
            val tabs = LinearLayout(context).apply {
                setPadding(context.dp(4), context.dp(4), context.dp(4), context.dp(4))
                background = context.surface(HomeStyle.background, 12)
            }
            fun tabBtn(id: String, label: String) = context.homeText(label, 13f, if (mode == id) HomeStyle.onAccent else HomeStyle.muted, "sans-serif-medium").apply {
                gravity = Gravity.CENTER
                background = context.pressable(if (mode == id) HomeStyle.accent else Color.TRANSPARENT, 9)
                setOnClickListener {
                    if (!busy) {
                        mode = id
                        errorText = ""
                        render()
                    }
                }
            }
            tabs.addView(tabBtn("login", "Sign In"), LinearLayout.LayoutParams(0, context.dp(38), 1f))
            tabs.addView(tabBtn("signup", "Create Account"), LinearLayout.LayoutParams(0, context.dp(38), 1f))
            card.addView(tabs, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = context.dp(12) })
        }

        if (errorText.isNotBlank()) {
            card.addView(
                context.homeText(errorText, 12.5f, Color.parseColor("#E11D48"), "sans-serif-medium").apply {
                    setPadding(context.dp(12), context.dp(9), context.dp(12), context.dp(9))
                    background = context.surface(Color.argb(28, 225, 29, 72), 10)
                },
                LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = context.dp(10) },
            )
        }

        when (mode) {
            "2fa" -> {
                val codeIn = styledInput("6-digit code or INKF-XXXX-XXXX")
                card.addView(codeIn, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = context.dp(12) })
                card.addView(primaryButton(if (busy) "Verifying…" else "Verify & Sign In") {
                    submit2fa(codeIn.text.toString().trim())
                })
                card.addView(secondaryButton("Back") {
                    challengeToken = ""; mode = "login"; errorText = ""; render()
                }, LinearLayout.LayoutParams(-1, context.dp(42)).apply { topMargin = context.dp(8) })
            }
            "signup" -> {
                val nameIn = styledInput("Full name")
                val handleIn = styledInput("Username (@handle)")
                val emailIn = styledInput("Email", email = true)
                val pwIn = styledInput("Password (10+ chars, mixed classes)", password = true)
                val cfIn = styledInput("Confirm password", password = true)
                card.addView(nameIn, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = context.dp(8) })
                card.addView(handleIn, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = context.dp(8) })
                card.addView(emailIn, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = context.dp(8) })
                card.addView(pwIn, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = context.dp(8) })
                card.addView(cfIn, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = context.dp(12) })
                card.addView(primaryButton(if (busy) "Creating…" else "Create Account") {
                    val pw = pwIn.text.toString()
                    val cf = cfIn.text.toString()
                    if (pw != cf) { errorText = "Passwords do not match."; render(); return@primaryButton }
                    val err = InkGrowthEngine.validatePasswordStrength(pw, emailIn.text.toString(), handleIn.text.toString())
                    if (err != null) { errorText = err; render(); return@primaryButton }
                    submitSignup(nameIn.text.toString().trim(), handleIn.text.toString().trim(), emailIn.text.toString().trim(), pw)
                })
            }
            else -> {
                val idIn = styledInput("Email or @handle", email = true)
                val pwIn = styledInput("Password", password = true)
                card.addView(idIn, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = context.dp(8) })
                card.addView(pwIn, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = context.dp(12) })
                card.addView(primaryButton(if (busy) "Signing in…" else "Sign In") {
                    submitLogin(idIn.text.toString().trim(), pwIn.text.toString())
                })
            }
        }

        card.addView(
            context.homeText("Secured with AndroidKeyStore AES-256-GCM · No fake demo login", 11.5f, HomeStyle.muted).apply {
                gravity = Gravity.CENTER
            },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(14) },
        )
    }

    private fun primaryButton(label: String, onClick: () -> Unit): TextView =
        context.homeText(label, 14.5f, HomeStyle.onAccent, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            isEnabled = !busy
            background = context.pressable(HomeStyle.accent, 12)
            layoutParams = LinearLayout.LayoutParams(-1, context.dp(46))
            setOnClickListener { if (!busy) onClick() }
        }

    private fun secondaryButton(label: String, onClick: () -> Unit): TextView =
        context.homeText(label, 13.5f, HomeStyle.ink, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            background = context.pressable(HomeStyle.background, 12)
            setOnClickListener { onClick() }
        }

    private fun postForm(route: String, params: Map<String, String>, onResult: (JSONObject?) -> Unit) {
        busy = true; errorText = ""; render()
        Thread {
            val res = runCatching {
                val url = CommunityLinks.route(serverUri, route).toURL()
                val body = params.entries.joinToString("&") { (k, v) ->
                    "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}"
                }
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    doOutput = true
                    connectTimeout = 10_000
                    readTimeout = 12_000
                    setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                    setRequestProperty("User-Agent", "InkframeAndroid/0.50")
                }
                try {
                    conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                    val stream = if (conn.responseCode >= 400) conn.errorStream else conn.inputStream
                    val text = stream?.bufferedReader()?.readText().orEmpty()
                    if (text.isBlank()) null else JSONObject(text)
                } finally {
                    conn.disconnect()
                }
            }.getOrNull()
            post {
                busy = false
                onResult(res)
            }
        }.start()
    }

    private fun finishSession(res: JSONObject) {
        val u = res.optJSONObject("user")
        val m = res.optJSONObject("membership")
        val session = AuthSession(
            token = res.optString("token"),
            csrf = res.optString("csrf"),
            userId = u?.optLong("id", 0L) ?: 0L,
            name = u?.optString("name").orEmpty(),
            handle = u?.optString("handle").orEmpty(),
            email = u?.optString("email").orEmpty(),
            bio = u?.optString("bio").orEmpty(),
            role = u?.optString("role", "member").orEmpty(),
            totpEnabled = u?.optBoolean("totpEnabled", false) ?: false,
            plan = m?.optString("plan", "free").orEmpty(),
            planStatus = m?.optString("status", "active").orEmpty(),
            sessionId = res.optString("sessionId"),
        )
        AuthSessionStore(context).save(session)
        onAuthenticated(session)
    }

    private fun submitLogin(identifier: String, password: String) {
        if (identifier.isBlank() || password.isBlank()) {
            errorText = "Enter your email (or @handle) and password."
            render(); return
        }
        postForm("inkframe/auth/login", mapOf("identifier" to identifier, "password" to password)) { res ->
            when {
                res == null -> { errorText = "Could not reach Inkframe server."; render() }
                res.optBoolean("requires2fa") -> {
                    challengeToken = res.optString("challengeToken")
                    mode = "2fa"
                    render()
                }
                res.optBoolean("authenticated") -> finishSession(res)
                else -> { errorText = res.optString("error").ifBlank { "Sign-in failed." }; render() }
            }
        }
    }

    private fun submitSignup(name: String, handle: String, email: String, password: String) {
        if (name.length < 2 || !email.contains("@")) {
            errorText = "Enter your name and a valid email address."
            render(); return
        }
        postForm("inkframe/auth/signup", mapOf("name" to name, "handle" to handle, "email" to email, "password" to password)) { res ->
            when {
                res == null -> { errorText = "Could not reach Inkframe server."; render() }
                res.optBoolean("authenticated") -> finishSession(res)
                else -> { errorText = res.optString("error").ifBlank { "Could not create account." }; render() }
            }
        }
    }

    private fun submit2fa(code: String) {
        if (code.isBlank()) { errorText = "Enter your verification code."; render(); return }
        postForm("inkframe/auth/2fa/verify", mapOf("challengeToken" to challengeToken, "code" to code)) { res ->
            when {
                res == null -> { errorText = "Could not reach Inkframe server."; render() }
                res.optBoolean("authenticated") -> finishSession(res)
                else -> { errorText = res.optString("error").ifBlank { "Invalid verification code." }; render() }
            }
        }
    }
}
