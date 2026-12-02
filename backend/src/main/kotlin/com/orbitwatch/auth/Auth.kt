package com.orbitwatch.auth

import at.favre.lib.crypto.bcrypt.BCrypt
import com.auth0.jwt.JWT
import com.auth0.jwt.JWTVerifier
import com.auth0.jwt.algorithms.Algorithm
import com.orbitwatch.config.JwtConfig
import com.orbitwatch.model.AuthResponse
import com.orbitwatch.model.UserDto
import com.orbitwatch.repo.RefreshTokenRepository
import com.orbitwatch.repo.UserRepository
import com.orbitwatch.service.conflict
import com.orbitwatch.service.badRequest
import com.orbitwatch.service.unauthorized
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Clock
import java.time.Duration
import java.util.Base64
import java.util.Date
import java.util.UUID

class PasswordHasher(private val cost: Int = 11) {
    fun hash(password: String): String = BCrypt.withDefaults().hashToString(cost, password.toCharArray())
    fun verify(password: String, hash: String): Boolean = BCrypt.verifyer().verify(password.toCharArray(), hash).verified
}

class JwtService(private val config: JwtConfig, private val clock: Clock = Clock.systemUTC()) {
    private val algorithm = Algorithm.HMAC256(config.secret)
    private val random = SecureRandom()

    val accessTtlSeconds: Long get() = Duration.ofMinutes(config.accessTtlMinutes).seconds

    fun verifier(): JWTVerifier = JWT.require(algorithm)
        .withIssuer(config.issuer)
        .withAudience(config.audience)
        .build()

    fun issueAccessToken(userId: UUID, email: String): String = JWT.create()
        .withIssuer(config.issuer)
        .withAudience(config.audience)
        .withSubject(userId.toString())
        .withClaim("email", email)
        .withIssuedAt(Date.from(clock.instant()))
        .withExpiresAt(Date.from(clock.instant().plusSeconds(accessTtlSeconds)))
        .sign(algorithm)

    /** Opaque random refresh token; only its SHA-256 is stored server-side. */
    fun newRefreshToken(): String {
        val bytes = ByteArray(32)
        random.nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    companion object {
        fun sha256Hex(s: String): String =
            MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}

class AuthService(
    private val users: UserRepository,
    private val refreshTokens: RefreshTokenRepository,
    private val jwt: JwtService,
    private val hasher: PasswordHasher,
    private val refreshTtl: Duration,
    private val clock: Clock = Clock.systemUTC(),
) {
    private val emailRegex = Regex("^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$")

    suspend fun register(rawEmail: String, password: String): AuthResponse {
        val email = rawEmail.trim().lowercase()
        if (!emailRegex.matches(email) || email.length > 254) throw badRequest("Enter a valid e-mail address")
        if (password.length < 8) throw badRequest("Password must be at least 8 characters")
        if (password.length > 72) throw badRequest("Password must be at most 72 characters")
        val id = users.create(email, hasher.hash(password), clock.millis()) ?: throw conflict("E-mail is already registered")
        return issueTokens(id, email)
    }

    suspend fun login(rawEmail: String, password: String): AuthResponse {
        val email = rawEmail.trim().lowercase()
        val user = users.findByEmail(email)
        // Same error for unknown e-mail and wrong password so accounts cannot be enumerated.
        if (user == null || !hasher.verify(password, user.passwordHash)) throw unauthorized("Invalid e-mail or password")
        return issueTokens(user.id, user.email)
    }

    suspend fun refresh(refreshToken: String): AuthResponse {
        val userId = refreshTokens.consume(JwtService.sha256Hex(refreshToken), clock.millis())
            ?: throw unauthorized("Refresh token is invalid or expired")
        val user = users.findById(userId) ?: throw unauthorized("Account no longer exists")
        return issueTokens(user.id, user.email)
    }

    private suspend fun issueTokens(id: UUID, email: String): AuthResponse {
        val refresh = jwt.newRefreshToken()
        refreshTokens.store(JwtService.sha256Hex(refresh), id, clock.millis() + refreshTtl.toMillis())
        return AuthResponse(
            accessToken = jwt.issueAccessToken(id, email),
            refreshToken = refresh,
            expiresInSeconds = jwt.accessTtlSeconds,
            user = UserDto(id.toString(), email),
        )
    }
}
