package com.nanobot.android

import com.nanobot.android.core.network.GatewayServerUrl
import com.nanobot.android.feature.settings.AppReleaseChannel
import com.nanobot.android.feature.settings.AppUpdateBuildInfo
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

@Module
@InstallIn(SingletonComponent::class)
object AppModule {
    /** Gateway 地址仍由 app 的 BuildConfig 提供，feature/core 不感知构建变体。 */
    @Provides
    @GatewayServerUrl
    fun provideGatewayServerUrl(): String = BuildConfig.NANOBOT_SERVER_URL

    /**
     * Settings feature 只能消费真实构建版本，不能自行读取 version.properties 或维护常量。
     * 测试包默认检查两个发布渠道，正式包和本地 Debug 默认只检查正式渠道。
     */
    @Provides
    fun provideAppUpdateBuildInfo(): AppUpdateBuildInfo = AppUpdateBuildInfo(
        versionName = BuildConfig.VERSION_NAME,
        versionCode = BuildConfig.VERSION_CODE,
        channel = if (BuildConfig.BUILD_TYPE == "dev") AppReleaseChannel.DEV else AppReleaseChannel.RELEASE,
    )
}
