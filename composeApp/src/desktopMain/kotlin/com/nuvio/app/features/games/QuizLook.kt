package com.nuvio.app.features.games

/** Every kind of round has its own light, its own signs and its own music. */
internal enum class QuizLook(val light: Long, val floor: Long, val signs: String, val music: QuizMusic) {
    SHOW(0xFFFFC857, 0xFF3D2E10, "", QuizMusic.THINK),
    BUZZ(0xFFFF4B4B, 0xFF4A1016, "🔴 ⚡ 🔔", QuizMusic.BUZZER),
    BOMB(0xFFFF8A3C, 0xFF4A2408, "💣 🔥 🧨", QuizMusic.FUSE),
    RACE(0xFF55E08A, 0xFF0C3B22, "🏃 ✅ ❌", QuizMusic.RACE),
    THIEF(0xFFB58CFF, 0xFF2A1748, "🦊 💰 🔦", QuizMusic.SNEAK),
    BOXES(0xFF4FD8E8, 0xFF0B3742, "🎁 💰 🧦", QuizMusic.SNEAK),
    LAST(0xFFC3CBD9, 0xFF262B36, "🪦 👻 🕯️", QuizMusic.HURRY),
    SCALE(0xFF6EA8FF, 0xFF10264F, "📏 ⬆️ ⬇️", QuizMusic.THINK),
    TASK(0xFF7BE0C3, 0xFF0F3A34, "🧩 🔤 🗂️", QuizMusic.CALM),
    NUMBER(0xFF9BD0FF, 0xFF12304A, "🔢 📐 🎯", QuizMusic.CALM),
    RIDDLE(0xFFFF8FD0, 0xFF451436, "🤪 🎬 🧠", QuizMusic.COMIC),
    STAGE(0xFFFF9F6E, 0xFF4A1D22, "🎭 👏 🎤", QuizMusic.COMIC),
    RISK(0xFFFFE066, 0xFF3A3405, "🎰 🍀 💸", QuizMusic.SNEAK),
    FOG(0xFFB9C7D6, 0xFF232C36, "🌫️ 👀 ❔", QuizMusic.THINK),
    DUEL(0xFFFF7A59, 0xFF43170E, "⚔️ 🎯 🥊", QuizMusic.BUZZER),
    FINALE(0xFFFFD700, 0xFF5A0F1E, "👑 🏆 ✨", QuizMusic.FINALE);

    val css: String get() = (floor and 0xFFFFFF).toString(16).padStart(6, '0')
    val accent: String get() = (light and 0xFFFFFF).toString(16).padStart(6, '0')
}
