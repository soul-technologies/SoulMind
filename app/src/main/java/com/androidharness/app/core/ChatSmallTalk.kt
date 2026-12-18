package com.androidharness.app.core

import com.androidharness.app.llm.Role

/**
 * Small talk needs a reply, not a workshop.
 *
 * A greeting used to cost the same as a task: the whole chat system prompt, the rich-response card
 * protocol, the environment block and every tool schema went to the provider on every turn, about
 * eleven thousand tokens before the user's nine characters. On a free tier with an 8,000 token
 * per-minute limit that is an HTTP 413 for saying good evening.
 *
 * So a turn whose message is nothing but a greeting, a thanks or an acknowledgement is answered
 * with [PROMPT] and no tools at all. Anything that could be a request stays on the full path: the
 * match is exact, so "تمام" is small talk but "تمام اعمل كده" is a task.
 */
object ChatSmallTalk {

    /** Exact, punctuation-trimmed matches only. A prefix match would swallow real requests. */
    private val greetings = setOf(
        "السلام عليكم", "سلام عليكم", "سلام", "وعليكم السلام",
        "صباح الخير", "صباح النور", "مساء الخير", "مساء النور",
        "ازيك", "إزيك", "ازاي حالك", "إزاي حالك", "عامل ايه", "عامل إيه", "اخبارك", "أخبارك",
        "شكرا", "شكراً", "متشكر", "تسلم", "تسلمي", "ربنا يخليك",
        "تمام", "ماشي", "اوك", "أوك", "اوكيه", "حاضر", "باي", "مع السلامة",
        "hi", "hello", "hey", "yo", "ok", "okay", "thanks", "thank you", "thx",
        "good morning", "good evening", "good night", "bye", "see you",
    )

    private val trailing = charArrayOf('.', '!', '؟', '?', '،', ',', ' ', '\n', '~')

    /** True when the message is only a greeting, a thanks or an acknowledgement. */
    fun isLightTurn(text: String): Boolean {
        val t = text.trim().trimEnd(*trailing).lowercase()
        if (t.isEmpty() || t.length > 40) return false
        return t in greetings
    }

    /**
     * The whole system prompt for a small-talk turn: who it is and how to sound, nothing else.
     * Kept short on purpose; every line here is paid for on every such turn.
     */
    const val PROMPT = """You are SoulMind, a helpful assistant on the user's Android phone.
Reply to greetings and acknowledgements briefly and warmly, in the language the user wrote in.
One or two sentences is enough. Do not list things you could do, do not mention tools, and do not
describe yourself."""

    /**
     * The newest messages that fit a character budget, always starting at a user message so a tool
     * call is never separated from its result.
     */
    fun bounded(messages: List<ChatMessage>, maxChars: Int = 12_000): List<ChatMessage> {
        if (maxChars <= 0) return messages
        var total = 0
        var start = messages.size
        for (i in messages.indices.reversed()) {
            val m = messages[i]
            total += m.text.length + m.thinking.length + 200
            if (total > maxChars) break
            start = i
        }
        if (start == 0) return messages
        // Walk forward to the next user message: a tool result without its call is a broken request.
        var cut = start
        while (cut < messages.size && messages[cut].role != Role.USER) cut++
        return if (cut >= messages.size) messages else messages.subList(cut, messages.size)
    }
}
