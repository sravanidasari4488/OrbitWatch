package com.orbitwatch.app.di

import android.content.Context
import androidx.room.Room
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import com.orbitwatch.app.BuildConfig
import com.orbitwatch.app.data.local.AppDatabase
import com.orbitwatch.app.data.local.PassDao
import com.orbitwatch.app.data.remote.AuthApi
import com.orbitwatch.app.data.remote.AuthInterceptor
import com.orbitwatch.app.data.remote.OrbitApi
import com.orbitwatch.app.data.remote.TokenAuthenticator
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import java.util.concurrent.TimeUnit
import javax.inject.Qualifier
import javax.inject.Singleton

@Qualifier @Retention(AnnotationRetention.BINARY) annotation class PlainClient
@Qualifier @Retention(AnnotationRetention.BINARY) annotation class AuthedClient

@Module
@InstallIn(SingletonComponent::class)
object AppModule {
    @Provides @Singleton
    fun json(): Json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

    private fun baseBuilder(): OkHttpClient.Builder = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .apply {
            if (BuildConfig.DEBUG) {
                addInterceptor(HttpLoggingInterceptor().apply { level = HttpLoggingInterceptor.Level.BASIC })
            }
        }

    @Provides @Singleton @PlainClient
    fun plainClient(): OkHttpClient = baseBuilder().build()

    @Provides @Singleton @AuthedClient
    fun authedClient(auth: AuthInterceptor, authenticator: TokenAuthenticator): OkHttpClient =
        baseBuilder().addInterceptor(auth).authenticator(authenticator).build()

    private fun retrofit(client: OkHttpClient, json: Json): Retrofit = Retrofit.Builder()
        .baseUrl(BuildConfig.API_BASE_URL)
        .client(client)
        .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
        .build()

    @Provides @Singleton
    fun authApi(@PlainClient client: OkHttpClient, json: Json): AuthApi = retrofit(client, json).create(AuthApi::class.java)

    @Provides @Singleton
    fun orbitApi(@AuthedClient client: OkHttpClient, json: Json): OrbitApi = retrofit(client, json).create(OrbitApi::class.java)

    @Provides @Singleton
    fun database(@ApplicationContext context: Context): AppDatabase =
        Room.databaseBuilder(context, AppDatabase::class.java, "orbitwatch.db").fallbackToDestructiveMigration().build()

    @Provides
    fun passDao(db: AppDatabase): PassDao = db.passDao()
}
