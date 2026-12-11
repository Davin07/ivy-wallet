package com.ivy.capture.di

import com.ivy.capture.data.AndroidPatternStore
import com.ivy.capture.engine.ml.PatternStore
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

@Module
@InstallIn(SingletonComponent::class)
abstract class CaptureModule {

    @Binds
    abstract fun bindPatternStore(impl: AndroidPatternStore): PatternStore
}
