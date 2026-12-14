package com.example.barofall.domain.model

/**
 * Recognized posture and fall states across the detection pipeline.
 */
enum class PostureState(val displayNameZh: String) {
    UNKNOWN("未知狀態"),
    STANDING("站立"),
    WALKING("走動"),
    RUNNING("跑步"),
    STAIRS_UP("上樓梯"),
    STAIRS_DOWN("下樓梯"),
    SIT_TRANSITION("坐下 / 起身"),
    LIE_TRANSITION("躺下 / 起身"),
    FALL_DETECTED("偵測到跌倒")
}
