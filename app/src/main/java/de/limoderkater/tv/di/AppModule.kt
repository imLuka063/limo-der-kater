package de.limoderkater.tv.di

import android.content.Context
import androidx.room.Room
import androidx.room.RoomDatabase
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import de.limoderkater.tv.data.db.LimoDatabase
import de.limoderkater.tv.data.network.HttpClients
import de.limoderkater.tv.data.network.PortalApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import javax.inject.Qualifier
import javax.inject.Singleton

/** Läuft so lange wie der App-Prozess, unabhängig von einzelnen Bildschirmen. */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class AppScope

@Module
@InstallIn(SingletonComponent::class)
object AppModule {

    @Provides @Singleton @AppScope
    fun appScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Provides @Singleton
    fun json(): Json = Json { ignoreUnknownKeys = true; isLenient = true; coerceInputValues = true; encodeDefaults = true }

    @Provides @Singleton
    fun database(@ApplicationContext context: Context): LimoDatabase =
        Room.databaseBuilder(context, LimoDatabase::class.java, "limo.db")
            .setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
            .build()

    @Provides fun sourceDao(db: LimoDatabase) = db.sources()
    @Provides fun catalogDao(db: LimoDatabase) = db.catalog()
    @Provides fun epgDao(db: LimoDatabase) = db.epg()
    @Provides fun userDao(db: LimoDatabase) = db.user()
    @Provides fun scheduleDao(db: LimoDatabase) = db.schedule()

    @Provides @Singleton
    fun portalApi(clients: HttpClients, json: Json): PortalApi = Retrofit.Builder()
        // Alle Aufrufe übergeben vollständige Adressen; die Basis wird nur formal benötigt.
        .baseUrl("http://localhost/")
        .callFactory(clients)
        .addConverterFactory(json.asConverterFactory("application/json; charset=utf-8".toMediaType()))
        .build()
        .create(PortalApi::class.java)
}
