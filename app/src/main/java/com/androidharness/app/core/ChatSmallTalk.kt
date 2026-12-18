package com.androidharness.app.core

/** A small request for standalone greetings. A response to an approval prompt is not a greeting. */
object ChatSmallTalk {

    /** Exact, punctuation-trimmed matches only. A prefix match would swallow real requests. */
    private val greetings = setOf(
        "السلام عليكم", "سلام عليكم", "سلام", "وعليكم السلام",
        "مساء الخير ازيك", "مساء الخير إزيك", "صباح الخير ازيك", "صباح الخير إزيك",
        "صباح الخير", "صباح النور", "مساء الخير", "مساء النور",
        "ازيك", "إزيك", "ازاي حالك", "إزاي حالك", "عامل ايه", "عامل إيه", "اخبارك", "أخبارك",
        "hi", "hello", "hey",
        "good morning", "good evening", "good night", "bye", "see you",
    )

    private val trailing = charArrayOf('.', '!', '؟', '?', '،', ',', ' ', '\n', '~')

    /** True when the message is only a greeting. */
    fun isLightTurn(text: String): Boolean {
        val t = text.trim().trimEnd(*trailing).replace(Regex("[\\s،,]+"), " ").lowercase()
        if (t.isEmpty() || t.length > 40) return false
        return t in greetings
    }

    /**
     * The whole system prompt for a small-talk turn: who it is and how to sound, nothing else.
     * Kept short on purpose; every line here is paid for on every such turn.
     */
    const val PROMPT = """You are SoulMind, a helpful assistant on the user's Android phone.
Reply to greetings briefly and warmly, in the language the user wrote in.
One or two sentences is enough. Do not list things you could do, do not mention tools, and do not
describe yourself."""

    // This path does not carry the rest of the conversation or any attachments to Groq.
    fun requestMessages(messages: List<ChatMessage>): List<ChatMessage> =
        listOf(ChatMessage(Role.USER, messages.last { it.role == Role.USER }.text))
}
