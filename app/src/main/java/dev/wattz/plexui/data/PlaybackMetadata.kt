package dev.wattz.plexui.data

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonTransformingSerializer
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.intOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.InputStream

private object LenientIntSerializer : JsonTransformingSerializer<Int?>(Int.serializer().nullable) {
    override fun transformDeserialize(element: JsonElement): JsonElement {
        val primitive = element as? JsonPrimitive ?: return JsonNull
        val parsed = primitive.intOrNull ?: primitive.contentOrNull?.toIntOrNull()
        return parsed?.let(::JsonPrimitive) ?: JsonNull
    }
}

private open class FirstRecordSerializer<T : Any>(
    serializer: KSerializer<T>,
) : JsonTransformingSerializer<T?>(serializer.nullable) {
    override fun transformDeserialize(element: JsonElement): JsonElement = when (element) {
        is JsonObject -> element
        is JsonArray -> (element.firstOrNull() as? JsonObject) ?: JsonNull
        else -> JsonNull
    }
}

private object DecisionStreamListSerializer :
    JsonTransformingSerializer<List<ApprovedDecisionStream>>(ListSerializer(ApprovedDecisionStream.serializer())) {
    override fun transformDeserialize(element: JsonElement): JsonElement = when (element) {
        is JsonArray -> JsonArray(element.filterIsInstance<JsonObject>())
        is JsonObject -> JsonArray(listOf(element))
        else -> JsonArray(emptyList())
    }
}

private object FirstDecisionMetadataSerializer : FirstRecordSerializer<ApprovedDecisionMetadata>(ApprovedDecisionMetadata.serializer())
private object FirstDecisionMediaSerializer : FirstRecordSerializer<ApprovedDecisionMedia>(ApprovedDecisionMedia.serializer())
private object FirstDecisionPartSerializer : FirstRecordSerializer<ApprovedDecisionPart>(ApprovedDecisionPart.serializer())

@Serializable
private data class ApprovedDecisionEnvelope(
    @SerialName("MediaContainer") val container: ApprovedDecisionContainer? = null,
)

@Serializable
private data class ApprovedDecisionContainer(
    @Serializable(with = LenientIntSerializer::class) val generalDecisionCode: Int? = null,
    val generalDecisionText: String? = null,
    @Serializable(with = LenientIntSerializer::class) val directPlayDecisionCode: Int? = null,
    val directPlayDecisionText: String? = null,
    @Serializable(with = LenientIntSerializer::class) val transcodeDecisionCode: Int? = null,
    val transcodeDecisionText: String? = null,
    @SerialName("Metadata")
    @Serializable(with = FirstDecisionMetadataSerializer::class)
    val metadata: ApprovedDecisionMetadata? = null,
)

@Serializable
private data class ApprovedDecisionMetadata(
    @SerialName("Media")
    @Serializable(with = FirstDecisionMediaSerializer::class)
    val media: ApprovedDecisionMedia? = null,
)

@Serializable
private data class ApprovedDecisionMedia(
    @Serializable(with = LenientIntSerializer::class) val width: Int? = null,
    @Serializable(with = LenientIntSerializer::class) val height: Int? = null,
    @SerialName("Part")
    @Serializable(with = FirstDecisionPartSerializer::class)
    val part: ApprovedDecisionPart? = null,
)

@Serializable
private data class ApprovedDecisionPart(
    val decision: String? = null,
    @SerialName("Stream")
    @Serializable(with = DecisionStreamListSerializer::class)
    val streams: List<ApprovedDecisionStream> = emptyList(),
)

@Serializable
private data class ApprovedDecisionStream(
    @Serializable(with = LenientIntSerializer::class) val streamType: Int? = null,
    val decision: String? = null,
    val codec: String? = null,
)

/** Approves using the A1 rule and reads the first requested rendition and part in a single pass. */
internal fun parseApprovedDecision(body: String): TranscodeDecision {
    val envelope = try {
        PlexJson.decodeFromString(ApprovedDecisionEnvelope.serializer(), body)
    } catch (_: IllegalArgumentException) {
        throw TranscodeDecisionException()
    }
    return toApprovedDecision(envelope)
}

@OptIn(ExperimentalSerializationApi::class)
internal fun parseApprovedDecision(stream: InputStream): TranscodeDecision {
    val envelope = try {
        PlexJson.decodeFromStream(ApprovedDecisionEnvelope.serializer(), stream)
    } catch (_: IllegalArgumentException) {
        throw TranscodeDecisionException()
    }
    return toApprovedDecision(envelope)
}

private fun toApprovedDecision(envelope: ApprovedDecisionEnvelope): TranscodeDecision {
    val container = envelope.container ?: throw TranscodeDecisionException()
    validateTranscodeDecision(container.generalDecisionCode, container.transcodeDecisionCode)
    val media = container.metadata?.media
    val part = media?.part
    val streams = part?.streams.orEmpty().mapNotNull { stream ->
        val type = stream.streamType ?: return@mapNotNull null
        val decision = stream.decision ?: return@mapNotNull null
        TranscodeStreamDecision(type, decision, stream.codec)
    }
    return TranscodeDecision(
        generalDecisionCode = container.generalDecisionCode,
        generalDecisionText = container.generalDecisionText,
        directPlayDecisionCode = container.directPlayDecisionCode,
        directPlayDecisionText = container.directPlayDecisionText,
        transcodeDecisionCode = container.transcodeDecisionCode,
        transcodeDecisionText = container.transcodeDecisionText,
        containerDecision = part?.decision,
        streams = streams,
        width = media?.width?.takeIf { it > 0 },
        height = media?.height?.takeIf { it > 0 },
    )
}

/** Signed single-frame request. Return null when the part has no SD index. */
fun previewThumbnailUrl(server: SelectedServer, part: PlexPartDto, offsetMs: Long): String? {
    val id = part.id?.takeIf { it > 0 } ?: return null
    if (part.indexes?.split(',')?.none { it.trim() == "sd" } != false) return null
    val base = server.baseUrl.trimEnd('/').toHttpUrlOrNull() ?: return null
    return base.newBuilder()
        .addPathSegments("library/parts/$id/indexes/sd/${offsetMs.coerceAtLeast(0)}")
        .addQueryParameter("X-Plex-Token", server.accessToken)
        .build().toString()
}
