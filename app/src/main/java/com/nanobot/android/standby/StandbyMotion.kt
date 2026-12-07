package com.nanobot.android.standby

import androidx.compose.ui.geometry.Offset

/**
 * 顺序与参考预览一致。注视坐标用脸部半径归一化，振幅也以半径为单位，
 * 所以同一套动作可跨平板、手机和分屏使用。
 */
internal enum class StandbyMotion(
    val x: Float,
    val y: Float,
    val tilt: Float,
    val lids: Float = 1f,
    val lift: Float = 0f,
    val sway: Float = 0f,
    val pulse: Float = 0f,
    val beats: Int = 6,
    val eyes: StandbyEyes = StandbyEyes.Open,
) {
    // 生命周期的姿势通过眼神和重心区分。倾听回到中线，思考抬眼，搜索左右扫视。
    Sleeping(0f, .24f, 7f, .14f, -.08f, pulse = .035f, beats = 3, eyes = StandbyEyes.Closed),
    Waking(.10f, -.17f, -12f, lift = .11f, pulse = .09f, beats = 4),
    Idle(.42f, -.39f, -23f),
    Listening(.06f, .02f, 21f),
    Thinking(-.28f, -.41f, -35f, .82f),
    Searching(0f, -.13f, -8f, 1.05f, sway = .46f, beats = 4),
    Working(.06f, .09f, 7f, .81f, sway = .07f, pulse = .026f, beats = 8),

    // 表情主要由眼睑形状、视线方向和重心变化表现，暖橙色圆脸仍是共同基准。
    Excited(.04f, -.30f, -14f, 1.16f, .19f, pulse = .055f, beats = 10),
    Surprised(-.08f, -.29f, 0f, 1.28f, .12f, pulse = .078f, beats = 4),
    Suspicious(-.33f, .03f, -19f, .47f, sway = .06f, beats = 3, eyes = StandbyEyes.Asymmetric),
    Angry(0f, .08f, 0f, .73f, sway = .041f, pulse = .045f, beats = 15, eyes = StandbyEyes.Scowl),
    Drowsy(.19f, .18f, 29f, .42f, -.10f, pulse = .021f, beats = 3),
    Happy(.07f, -.19f, -8f, lift = .09f, sway = .04f, beats = 5, eyes = StandbyEyes.Smile),
    Curious(.30f, -.18f, 33f, .90f, sway = .14f, beats = 4, eyes = StandbyEyes.Asymmetric),
    Confused(-.18f, -.09f, -34f, .74f, sway = .17f, beats = 5, eyes = StandbyEyes.Asymmetric),
    Bored(.34f, .13f, 14f, .33f, -.06f, sway = .042f, beats = 3),
    Proud(.13f, -.40f, -26f, .69f, .065f, beats = 3, eyes = StandbyEyes.Smile),
    Shy(-.34f, .22f, 17f, .63f, -.045f, sway = .08f, beats = 4),
    Sad(-.08f, .31f, 9f, .53f, -.12f, beats = 3, eyes = StandbyEyes.Worried),
    Laughing(0f, .05f, -7f, lift = .14f, pulse = .058f, beats = 12, eyes = StandbyEyes.Smile),
    Scared(.06f, -.04f, -14f, 1.10f, sway = .05f, pulse = .06f, beats = 17, eyes = StandbyEyes.Worried),
    Playful(0f, -.12f, -25f, lift = .22f, sway = .25f, pulse = .07f, beats = 7, eyes = StandbyEyes.Asymmetric),
    Celebrate(0f, -.19f, 8f, lift = .18f, pulse = .06f, beats = 5, eyes = StandbyEyes.Smile),

    // 这些动作有独立的几何反馈，避免圈、扫线和进度看起来都是同一种呼吸。
    Orbit(.04f, -.04f, -15f, sway = .13f, beats = 3),
    Radar(0f, -.05f, 0f, .65f, beats = 4),
    Progress(.02f, .04f, 6f, .80f, beats = 3),
    Spawning(0f, -.03f, -9f, lift = .09f, pulse = .12f, beats = 4),
    Humming(.04f, -.06f, 8f, pulse = .028f, beats = 24),
    Dictating(-.08f, -.20f, -11f, sway = .06f, pulse = .028f, beats = 12),
    Writing(.20f, .17f, 19f, .81f, sway = .24f, beats = 6),
    Sending(.34f, -.11f, 18f, lift = .09f, sway = .19f, beats = 4),
    Receiving(-.32f, .06f, -19f, .89f, sway = .13f, beats = 4),
    Uploading(.08f, -.34f, -12f, .91f, lift = .15f, beats = 4),
    Alerting(0f, -.13f, 0f, 1.22f, lift = .08f, pulse = .075f, beats = 8),
    PoweringDown(.03f, .25f, 14f, .24f, -.10f, pulse = .10f, beats = 3, eyes = StandbyEyes.Closed),
}

internal enum class StandbyEyes { Open, Closed, Smile, Asymmetric, Scowl, Worried }

internal fun StandbyVoice.mascotMotion(): StandbyMotion = when (this) {
    StandbyVoice.Idle -> StandbyMotion.Idle
    StandbyVoice.Listening -> StandbyMotion.Listening
    StandbyVoice.Processing -> StandbyMotion.Thinking
    StandbyVoice.Speaking -> StandbyMotion.Humming
}

internal val StandbyMotion.faceTarget: Offset get() = Offset(x, y)
