package com.niki914.okia.conversation

import kotlinx.serialization.json.Json

class JsonSessionCodec(private val json: Json = Json) : SessionCodec {

    override fun encode(snapshot: SessionSnapshot): String =
        json.encodeToString(SessionSnapshot.serializer(), snapshot)

    override fun decode(raw: String): SessionSnapshot =
        json.decodeFromString(SessionSnapshot.serializer(), raw)
}
