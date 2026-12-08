package com.nanobot.android.core.transport

import com.nanobot.android.core.network.GatewayMutationTransport
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object GatewayMutationModule {
    /** 门面和聊天共用同一条认证 Socket，重连和请求编号仍由 NanobotTransport 管理。 */
    @Provides
    @Singleton
    fun provideGatewayMutationTransport(transport: NanobotTransport): GatewayMutationTransport =
        GatewayMutationTransport(transport::requestWebUiMutation)
}
