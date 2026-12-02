package me.shirazu.mizar.kit.account

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.KSerializer
import me.shirazu.mizar.kit.HttpRequest
import me.shirazu.mizar.kit.HttpResponse
import me.shirazu.mizar.kit.HttpTransport
import me.shirazu.mizar.kit.OkHttpHttpTransport
import me.shirazu.mizar.kit.WIRE_JSON
import java.io.IOException
import java.net.URI

/**
 * One account failure, in the shape the callers branch on.
 *
 * [code] is the service's `error` string whenever it sent one; the HTTP status is
 * only a fallback. That ordering matters: the service answers `INVITE_EXPIRED`
 * with 410 and `USERNAME_TAKEN` with 409, so a client that switched on status
 * would explain the wrong problem.
 */
class AccountError(
    val code: String,
    override val message: String,
    val status: Int = 0,
    val retryable: Boolean = false,
) : Exception(message) {

    /** Whether this failure means the stored session is no longer valid. */
    val requiresReauthentication: Boolean
        get() = status == 401 || code in REAUTHENTICATING

    private companion object {
        val REAUTHENTICATING = setOf("UNAUTHENTICATED", "SESSION_REVOKED", "ACCOUNT_DISABLED")
    }
}

/**
 * The account HTTP API.
 *
 * Same transport seam as [me.shirazu.mizar.kit.PairingClient]: every request goes
 * through [HttpTransport], so the interesting behaviour — which header is set,
 * whether a 401 is distinguishable from a 500 — is testable on the JVM without a
 * server.
 *
 * Nothing here is required for the app to work. Every free feature runs without a
 * token, so a failure in this class must never be able to break the rest.
 */
class AccountClient(
    private val baseUrl: String = DEFAULT_BASE_URL,
    private val transport: HttpTransport = OkHttpHttpTransport(),
    private val appVersion: String? = null,
) : AccountApi, AccountSurveysApi, AccountAnnouncementsApi, AccountDesktopsApi {

    /**
     * Create an account.
     *
     * A server with mail configured refuses this without a [code]
     * (`EMAIL_VERIFICATION_REQUIRED`, 428) and wants [registerStart] first; one
     * without mail ignores the field. The caller decides which by trying this
     * once, so the same build works against both deployments.
     */
    override suspend fun register(
        username: String,
        email: String,
        password: String,
        device: AccountDevicePayload,
        code: String?,
    ): AccountAuth = decode(
        send(
            "POST", "/register", token = null,
            body = WIRE_JSON.encodeToString(
                RegisterBody.serializer(),
                RegisterBody(username, email, password, code?.takeIf { it.isNotBlank() }, device),
            ),
        ),
        AccountAuth.serializer(),
    )

    /**
     * Ask for the registration code, creating nothing yet.
     *
     * A server with no mail configured answers `MAIL_UNAVAILABLE` (503): there is
     * no code to send, so the caller falls back to registering without one.
     */
    override suspend fun registerStart(
        username: String,
        email: String,
        password: String,
        device: AccountDevicePayload,
    ): EmailChallenge {
        val envelope = decode(
            send(
                "POST", "/register/start", token = null,
                body = WIRE_JSON.encodeToString(
                    RegisterBody.serializer(),
                    RegisterBody(username, email, password, null, device),
                ),
            ),
            EmailChallengeEnvelope.serializer(),
        )
        return EmailChallenge(
            email = envelope.email.ifBlank { email },
            expiresAt = envelope.expiresAt,
            resendAfterSeconds = envelope.resendAfterSeconds,
        )
    }

    override suspend fun login(
        identifier: String,
        password: String,
        device: AccountDevicePayload,
    ): AccountAuth = decode(
        send(
            "POST", "/login", token = null,
            body = WIRE_JSON.encodeToString(LoginBody.serializer(), LoginBody(identifier, password, device)),
        ),
        AccountAuth.serializer(),
    )

    /**
     * Ask for a password-reset code.
     *
     * The service answers the same way for an unknown address, so this cannot be
     * used to find out whether an account exists.
     */
    override suspend fun resetStart(email: String): EmailChallenge {
        val envelope = decode(
            send(
                "POST", "/password/reset/start", token = null,
                body = WIRE_JSON.encodeToString(EmailBody.serializer(), EmailBody(email)),
            ),
            EmailChallengeEnvelope.serializer(),
        )
        return EmailChallenge(envelope.email.ifBlank { email }, envelope.expiresAt, envelope.resendAfterSeconds)
    }

    /**
     * Finish a password reset.
     *
     * The service signs this device in on the way through, so a forgotten password
     * no longer strands somebody at the login form.
     */
    override suspend fun resetComplete(
        email: String,
        code: String,
        password: String,
        device: AccountDevicePayload,
    ): AccountAuth = decode(
        send(
            "POST", "/password/reset/complete", token = null,
            body = WIRE_JSON.encodeToString(ResetBody.serializer(), ResetBody(email, code, password, device)),
        ),
        AccountAuth.serializer(),
    )

    /**
     * Begin a GitHub sign-in.
     *
     * With a [token] this is a *link* request: the browser flow ends by attaching
     * GitHub to that account instead of signing in. The token never leaves the
     * service's own store, and the APK carries neither a client id nor a secret.
     */
    override suspend fun githubStart(device: AccountDevicePayload, token: String?): GithubStart = decode(
        send(
            "POST", "/github/start", token = token,
            body = WIRE_JSON.encodeToString(GithubStartBody.serializer(), GithubStartBody(device)),
        ),
        GithubStart.serializer(),
    )

    /** Trade the one-time handoff from the landing page for a real session. */
    override suspend fun githubExchange(handoff: String, device: AccountDevicePayload): AccountAuth = decode(
        send(
            "POST", "/github/exchange", token = null,
            body = WIRE_JSON.encodeToString(
                GithubExchangeBody.serializer(),
                GithubExchangeBody(handoff, device),
            ),
        ),
        AccountAuth.serializer(),
    )

    /** The current profile; also the probe that tells a stale token from an outage. */
    override suspend fun me(token: String, deviceId: String): AccountUser = decode(
        send("GET", "/me", token = token, extraHeaders = mapOf(CLIENT_ID_HEADER to deviceId)),
        UserEnvelope.serializer(),
    ).user

    // ── surveys ─────────────────────────────────────────────────────────────

    /**
     * The questionnaires this account may fill in.
     *
     * The relay owns the definitions and the payout; the phone only draws and
     * submits. Each survey already says whether this account finished it, so there is
     * no second "did I answer this" call.
     */
    override suspend fun surveys(token: String): List<Survey> = decode(
        send("GET", "/surveys", token = token),
        SurveyListEnvelope.serializer(),
    ).surveys

    /**
     * Submit one filled-in questionnaire.
     *
     * The answer carries the updated profile (the reward is already applied to
     * `plan` / `paidUntil`) and the number of days granted. The relay is the
     * authority on both: a phone that computed the new expiry itself would disagree
     * with the server the moment two rewards stack.
     */
    override suspend fun submitSurvey(
        token: String,
        surveyId: String,
        answers: List<SurveyAnswer>,
    ): SurveySubmission = decode(
        send(
            "POST", "/surveys/submit", token = token,
            body = WIRE_JSON.encodeToString(
                SurveySubmitBody.serializer(),
                SurveySubmitBody(surveyId, answers),
            ),
        ),
        SurveySubmission.serializer(),
    )

    // ── announcements ───────────────────────────────────────────────────────

    /**
     * The banners live right now.
     *
     * The polling fallback for a phone that cannot hold the announcement socket. Also
     * the read a foreground refresh makes once, so a banner created while the app was
     * suspended is not missed.
     */
    override suspend fun announcements(token: String): List<Announcement> = decode(
        send("GET", "/announcements", token = token),
        AnnouncementListEnvelope.serializer(),
    ).announcements

    override suspend fun logout(token: String) {
        send("POST", "/logout", token = token, body = null)
    }

    override suspend fun delete(token: String) {
        send(
            "POST", "/delete", token = token,
            body = WIRE_JSON.encodeToString(DeleteBody.serializer(), DeleteBody("DELETE")),
        )
    }

    override suspend fun removeDevice(token: String, deviceId: String) {
        val answer = decode(
            send("DELETE", "/devices/${deviceId.trim()}", token = token),
            DeviceRemovalEnvelope.serializer(),
        )
        if (!answer.ok) {
            throw AccountError(
                code = "MALFORMED_RESPONSE",
                message = "The account server did not confirm the device removal.",
                status = 200,
            )
        }
    }

    override suspend fun redeem(token: String, code: String): AccountUser = decode(
        send(
            "POST", "/invite/redeem", token = token,
            body = WIRE_JSON.encodeToString(RedeemBody.serializer(), RedeemBody(code)),
        ),
        UserEnvelope.serializer(),
    ).user

    /** The account's computers, newest state from the relay's tunnel table. */
    override suspend fun desktops(token: String): List<AccountDesktop> = decode(
        send("GET", "/desktops", token = token),
        DesktopsEnvelope.serializer(),
    ).desktops

    /**
     * Ask a connected computer for a token this phone may use.
     *
     * The engine travels in the body because the relay asks that computer to mint a
     * token already scoped to it; the token then answers only that agent's rows.
     */
    override suspend fun connectToDesktop(
        token: String,
        deviceId: String,
        engine: String?,
    ): DesktopConnection = decode(
        send(
            "POST", "/connect", token = token,
            body = WIRE_JSON.encodeToString(
                ConnectDesktopBody.serializer(),
                ConnectDesktopBody(deviceId = deviceId, engine = engine?.takeIf { it.isNotBlank() }),
            ),
        ),
        DesktopConnection.serializer(),
    )

    /** The device object this install sends. */
    fun device(id: String, name: String, model: String): AccountDevicePayload =
        AccountDevicePayload(
            id = id,
            name = name,
            model = model,
            platform = "android",
            appVersion = appVersion ?: "0",
        )

    // ── transport ───────────────────────────────────────────────────────────

    private suspend fun send(
        method: String,
        path: String,
        token: String?,
        body: String? = null,
        extraHeaders: Map<String, String> = emptyMap(),
    ): HttpResponse {
        val headers = buildMap {
            put("accept", "application/json")
            if (body != null) put("content-type", "application/json")
            token?.takeIf { it.isNotEmpty() }?.let { put("authorization", "Bearer $it") }
            putAll(extraHeaders)
        }
        val response = try {
            transport.send(
                HttpRequest(method = method, url = url(path), headers = headers, body = body),
            )
        } catch (error: CancellationException) {
            throw error
        } catch (error: IOException) {
            // A timeout and a dead network are the same code on purpose: both mean
            // "nothing was answered", and both keep the cached profile.
            throw AccountError("NETWORK", error.message ?: "the account service could not be reached", status = 0, retryable = true)
        } catch (error: Exception) {
            throw AccountError("NETWORK", error.message ?: "the account service could not be reached", status = 0, retryable = true)
        }
        if (response.status !in 200..299 || response.status == 204) throw failure(response)
        return response
    }

    private fun <T> decode(response: HttpResponse, serializer: KSerializer<T>): T = try {
        WIRE_JSON.decodeFromString(serializer, response.body)
    } catch (_: Exception) {
        throw AccountError("MALFORMED_RESPONSE", "the account service answered something this app could not read", response.status)
    }

    private fun failure(response: HttpResponse): AccountError {
        val reported = runCatching {
            WIRE_JSON.decodeFromString(ErrorBody.serializer(), response.body)
        }.getOrNull()?.takeIf { it.error.isNotBlank() }

        val code = reported?.error ?: when (response.status) {
            400 -> "INVALID_INPUT"
            401 -> "UNAUTHENTICATED"
            403 -> "ACCOUNT_DISABLED"
            404, 204 -> "MALFORMED_RESPONSE"
            429 -> "RATE_LIMITED"
            else -> if (response.status >= 500) "INTERNAL" else "INVALID_INPUT"
        }
        val message = reported?.message?.takeIf { it.isNotBlank() } ?: describe(code, response.status)
        return AccountError(
            code = code,
            message = message,
            status = response.status,
            retryable = code in RETRYABLE || response.status >= 500,
        )
    }

    private fun url(path: String): String = baseUrl.trimEnd('/') + path

    companion object {
        const val DEFAULT_BASE_URL = "https://dshmizar-1.shirazu-nagisa.com/account/v1"
        const val CLIENT_ID_HEADER = "x-mizar-client-id"

        private val RETRYABLE = setOf(
            "RATE_LIMITED",
            "INTERNAL",
            "GITHUB_UNAVAILABLE",
            "GITHUB_EXCHANGE_FAILED",
        )

        /**
         * Whether a relay is the host that owns the account store.
         *
         * The paid relay verifies a session token; a free relay only meters by its
         * hash. Handing the token to anything but the account origin is handing out
         * a credential for no benefit, so this comparison decides where
         * `x-mizar-session` may go. Origin, not host: the AVD's mock account server
         * and its relay can share an address and differ only by port.
         */
        fun isAccountOrigin(relayBaseUrl: String?, accountBaseUrl: String = DEFAULT_BASE_URL): Boolean {
            val left = origin(relayBaseUrl ?: return false) ?: return false
            val right = origin(accountBaseUrl) ?: return false
            return left == right
        }

        private fun origin(value: String): String? {
            val parsed = try {
                URI(value)
            } catch (_: Exception) {
                return null
            }
            val host = parsed.host?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
            val scheme = parsed.scheme?.lowercase() ?: return null
            val port = if (parsed.port > 0) parsed.port else if (scheme == "https") 443 else 80
            return "$scheme://$host:$port"
        }

        private fun describe(code: String, status: Int): String = when (code) {
            "UNAUTHENTICATED" -> "that username or password was not accepted"
            "SESSION_REVOKED" -> "this phone was signed out"
            "ACCOUNT_DISABLED" -> "this account is disabled"
            "RATE_LIMITED" -> "too many attempts; try again in a few minutes"
            "USERNAME_TAKEN" -> "that username is already taken"
            "EMAIL_TAKEN" -> "that email is already registered"
            "INVITE_INVALID" -> "that invite code is not valid"
            "INVITE_EXPIRED" -> "that invite code has expired"
            "INVITE_USED_UP" -> "that invite code has been used up"
            "GITHUB_EMAIL_CONFLICT" -> "this email belongs to a password account; sign in with the password first"
            "GITHUB_ACCOUNT_CONFLICT" -> "this GitHub account is already linked to another account"
            "GITHUB_ALREADY_LINKED" -> "this account is already linked to a different GitHub account"
            "GITHUB_HANDOFF_EXPIRED" -> "that sign-in code has expired; start again"
            "GITHUB_STATE_EXPIRED" -> "that sign-in took too long; start again"
            "INTERNAL" -> "the account service had a problem"
            else -> "the account service refused the request ($status)"
        }
    }
}
