package com.focusguard.app.di

import android.content.Context
import androidx.room.Room
import com.focusguard.app.data.db.AppDatabase
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AppModule {
    @Provides @Singleton
    fun database(@ApplicationContext ctx: Context): AppDatabase =
        Room.databaseBuilder(ctx, AppDatabase::class.java, "focusguard.db")
            .addMigrations(AppDatabase.MIGRATION_1_2, AppDatabase.MIGRATION_2_3, AppDatabase.MIGRATION_3_4, AppDatabase.MIGRATION_4_5)
            .build()

    @Provides fun featureRuleDao(db: AppDatabase) = db.featureRuleDao()
    @Provides fun distractingAppDao(db: AppDatabase) = db.distractingAppDao()
    @Provides fun scheduleDao(db: AppDatabase) = db.scheduleDao()
    @Provides fun focusSessionDao(db: AppDatabase) = db.focusSessionDao()
    @Provides fun appLimitDao(db: AppDatabase) = db.appLimitDao()
    @Provides fun blockEventDao(db: AppDatabase) = db.blockEventDao()
    @Provides fun statDao(db: AppDatabase) = db.statDao()
    @Provides fun goalDao(db: AppDatabase) = db.goalDao()
}
