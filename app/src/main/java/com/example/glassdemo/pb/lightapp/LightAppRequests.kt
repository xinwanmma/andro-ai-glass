package com.example.glassdemo.pb.lightapp

import com.antgroup.glasses.nearsome.nsms.pb.GpassBusinessMessage
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToByteArray
import kotlinx.serialization.protobuf.ProtoBuf
import kotlinx.serialization.protobuf.ProtoNumber

/** 字段编号对应 gPassProto/lightapp/lightapp.proto。 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
internal class LightAppRouteAppRequest(
    @ProtoNumber(1) val version: Int = 1,
    @ProtoNumber(2) val packageId: String,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    @ProtoNumber(3) val page: String? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    @ProtoNumber(4) val paramsJson: String? = null,
)

@OptIn(ExperimentalSerializationApi::class)
internal object LightAppRequests {
    // version=1 是业务协议必传字段，显式编码默认值。
    private val protobuf = ProtoBuf { encodeDefaults = true }
    /**
     * 路由到 RPK：未打开时启动，已打开时更新页面参数（例如文案 Title、Text）。
     * 仅打开应用时只传 packageId；空页面和空参数不编码，使用 manifest 默认入口。
     */
    fun route(packageId: String, page: String = "", paramsJson: String = ""): ByteArray = GpassBusinessMessage(
        action = 1,
        payload = protobuf.encodeToByteArray(
            LightAppRouteAppRequest(
                packageId = packageId,
                page = page.takeIf { it.isNotEmpty() },
                paramsJson = paramsJson.takeIf { it.isNotEmpty() },
            ),
        ),
    ).toProtoBytes()

}
