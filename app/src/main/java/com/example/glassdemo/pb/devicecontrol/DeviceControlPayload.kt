package com.example.glassdemo.pb.devicecontrol

import com.antgroup.glasses.nearsome.nsms.pb.GpassBusinessMessage
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.protobuf.ProtoBuf
import kotlinx.serialization.protobuf.ProtoNumber

/** 接收所需字段，与 gPassProto/device_control/device_control.proto 保持一致。 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
internal class DeviceControlPayload(
    @ProtoNumber(7) val takePhotoResult: TakePhotoResultPayload? = null,
    @ProtoNumber(8) val error: DeviceControlErrorPayload? = null,
) {
    companion object {
        const val ACTION_TAKE_PHOTO = 9

        /** 旧固件可能省略 type，故不以 type=RESPONSE 作为必要条件。解析异常交由调用方处理。 */
        fun photoFrom(message: GpassBusinessMessage): TakePhotoResultPayload? {
            if (message.action != ACTION_TAKE_PHOTO || message.code != 0 || message.payload.isEmpty()) {
                return null
            }
            val payload = ProtoBuf.decodeFromByteArray<DeviceControlPayload>(message.payload)
            if (payload.error != null) return null
            return payload.takePhotoResult?.takeIf { it.imageData.isNotEmpty() }
        }
    }
}

@OptIn(ExperimentalSerializationApi::class)
@Serializable
internal class TakePhotoResultPayload(
    @ProtoNumber(1) val format: String = "",
    @ProtoNumber(2) val width: Int = 0,
    @ProtoNumber(3) val height: Int = 0,
    @ProtoNumber(4) val orientation: Int = 0,
    @ProtoNumber(5) val timestampMs: Long = 0,
    @ProtoNumber(6) val imageData: ByteArray = byteArrayOf(),
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
internal class DeviceControlErrorPayload(
    @ProtoNumber(1) val code: String = "",
    @ProtoNumber(2) val message: String = "",
)
