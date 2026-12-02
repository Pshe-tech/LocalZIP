package com.aistudio.sevenzipmobile.data.di

import com.aistudio.sevenzipmobile.data.repository.ArchiveRepositoryImpl
import com.aistudio.sevenzipmobile.data.work.WorkManagerArchiveScheduler
import com.aistudio.sevenzipmobile.domain.repository.ArchiveRepository
import com.aistudio.sevenzipmobile.domain.repository.BackgroundArchiveScheduler
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class DataModule {

    @Binds
    @Singleton
    abstract fun bindArchiveRepository(impl: ArchiveRepositoryImpl): ArchiveRepository

    @Binds
    @Singleton
    abstract fun bindBackgroundArchiveScheduler(
        impl: WorkManagerArchiveScheduler,
    ): BackgroundArchiveScheduler
}
