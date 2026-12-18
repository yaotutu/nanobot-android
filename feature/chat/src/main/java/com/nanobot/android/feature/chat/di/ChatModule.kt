package com.nanobot.android.feature.chat.di

import com.nanobot.android.feature.chat.ChatRepository
import com.nanobot.android.feature.chat.data.DefaultChatRepository
import com.nanobot.android.feature.chat.media.AttachmentEncoder
import com.nanobot.android.feature.chat.media.AttachmentEncoding
import com.nanobot.android.feature.chat.media.NativeVoiceRecorder
import com.nanobot.android.feature.chat.media.VoiceRecorder
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

@Module
@InstallIn(SingletonComponent::class)
abstract class ChatModule {
    @Binds abstract fun bindChatRepository(implementation: DefaultChatRepository): ChatRepository
    @Binds abstract fun bindVoiceRecorder(implementation: NativeVoiceRecorder): VoiceRecorder
    @Binds abstract fun bindAttachmentEncoding(implementation: AttachmentEncoder): AttachmentEncoding
}
