package com.nanobot.android.feature.auth

import com.nanobot.android.core.model.GatewayProfileProvider
import com.nanobot.android.core.model.GatewayRuntimeSnapshotProvider
import com.nanobot.android.core.model.IngressLimitsProvider
import com.nanobot.android.core.network.ApiCredentialProvider
import com.nanobot.android.core.network.GatewayEndpointProvider
import com.nanobot.android.core.transport.WebSocketCredentialProvider
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class AuthModule {
    @Binds abstract fun bindAuthBootstrapGateway(implementation: DefaultAuthBootstrapGateway): AuthBootstrapGateway
    @Binds abstract fun bindAuthGatewayConfigStore(implementation: DefaultAuthGatewayConfigStore): AuthGatewayConfigStore

    /** 通信层只依赖最小凭据接口；登录状态仓库不再充当 Token 快照容器。 */
    @Binds abstract fun bindGatewayEndpointProvider(manager: GatewayCredentialManager): GatewayEndpointProvider
    @Binds abstract fun bindApiCredentialProvider(manager: GatewayCredentialManager): ApiCredentialProvider
    @Binds abstract fun bindWebSocketCredentialProvider(manager: GatewayCredentialManager): WebSocketCredentialProvider

    /** 业务层只读取无敏感凭据的运行时元数据和上传限制。 */
    @Binds abstract fun bindIngressLimitsProvider(manager: GatewayCredentialManager): IngressLimitsProvider
    @Binds abstract fun bindGatewayRuntimeSnapshotProvider(manager: GatewayCredentialManager): GatewayRuntimeSnapshotProvider
    @Binds abstract fun bindGatewayProfileProvider(manager: GatewayCredentialManager): GatewayProfileProvider

    companion object {
        @Provides
        @Singleton
        internal fun provideMonotonicClock(): MonotonicClock = SystemMonotonicClock
    }
}
