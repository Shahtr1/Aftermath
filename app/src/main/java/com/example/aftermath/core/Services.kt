package com.example.aftermath.core

import android.content.Context
import androidx.room.Room
import com.example.aftermath.core.database.LedgerDatabase
import com.example.aftermath.domain.FinancialClock
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.time.Clock
import javax.inject.Singleton
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

@Module
@InstallIn(SingletonComponent::class)
object Services {
    @Provides @Singleton
    fun database(@ApplicationContext context: Context): LedgerDatabase {
        net.zetetic.database.Logger.setTarget(net.zetetic.database.NoopTarget())
        System.loadLibrary("sqlcipher")
        return Room.databaseBuilder(context, LedgerDatabase::class.java, "aftermath.db")
            .openHelperFactory(SupportOpenHelperFactory(DatabaseKey.load(context, "aftermath.db")))
            .build()
    }

    @Provides @Singleton
    fun clock(): FinancialClock = FinancialClock(Clock.systemUTC())
}
