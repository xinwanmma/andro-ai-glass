package com.example.glassdemo

import com.antgroup.glasses.nearsome.constant.ErrorCode
import com.antgroup.glasses.nearsome.nsms.DeviceType
import com.antgroup.glasses.nearsome.nsms.pb.GpassBusinessMessage
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

/** Exercises the exported SDK binary, not a source-project dependency. */
class SdkBinaryIntegrationTest {
    @Test
    fun protobufRoundTripSurvivesSdkObfuscation() {
        val input = GpassBusinessMessage(
            action = 3,
            type = GpassBusinessMessage.Type.RESPONSE,
            seq = "binary-sdk-test",
            code = 0,
            message = "ok",
            payload = byteArrayOf(0, 1, 127, -1),
        )
        val output = GpassBusinessMessage.fromProtoBytes(input.toProtoBytes())
        assertEquals(input, output)
        assertArrayEquals(input.payload, output.payload)
    }

    @Test
    fun publicEnumsRemainCallable() {
        assertEquals(DeviceType.GLASS, DeviceType.valueOf("GLASS"))
        assertEquals(ErrorCode.SUCCESS, ErrorCode.valueOf("SUCCESS"))
    }
}
