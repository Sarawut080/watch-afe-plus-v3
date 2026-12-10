package com.example.watchsepawv2.data

import com.google.common.truth.Truth.assertThat
import org.json.JSONObject
import org.junit.Test

class AesCryptoTest {
    @Test
    fun `encrypt then decrypt round trips including thai text`() {
        val plain = """{"uId":"1","msg":"สวัสดี ผู้ดูแล"}"""
        assertThat(AesCrypto.decrypt(AesCrypto.encrypt(plain))).isEqualTo(plain)
    }

    @Test
    fun `iv is random per message`() {
        val a = AesCrypto.encrypt("same").getString("iv")
        val b = AesCrypto.encrypt("same").getString("iv")
        assertThat(a).isNotEqualTo(b)
    }

    @Test
    fun `output has iv and ciphertext without line breaks`() {
        val json = AesCrypto.encrypt("x".repeat(500))
        assertThat(json.has("iv")).isTrue()
        assertThat(json.getString("ciphertext")).doesNotContain("\n")
        assertThat(AesCrypto.hexToBytes("6c28").toList()).containsExactly(0x6c.toByte(), 0x28.toByte()).inOrder()
    }
}

class ApiPayloadsTest {

    @Test
    fun `url has no double slash`() {
        assertThat(ApiConfig.url("api/sentFall")).isEqualTo("${ApiConfig.BASE_URL}/api/sentFall")
        assertThat(ApiConfig.url("/api/sentFall")).doesNotContain("//api")
        assertThat(ApiConfig.BASE_URL.endsWith("/")).isFalse()
    }

    @Test
    fun `fall payload has backend field names and string values`() {
        val j = ApiPayloads.fall("7", "9", 1f, 2f, 3f, 2, 13.5, 100.25)
        assertThat(j.getString("users_id")).isEqualTo("7")
        assertThat(j.getString("takecare_id")).isEqualTo("9")
        assertThat(j.getString("x_axis")).isEqualTo("1.0")
        assertThat(j.getString("fall_status")).isEqualTo("2")
        assertThat(j.getString("latitude")).isEqualTo("13.5")
        assertThat(j.getString("longitude")).isEqualTo("100.25")
    }

    @Test
    fun `vitals and location payloads`() {
        val hr = ApiPayloads.heartRate("1", "2", 72, 0)
        assertThat(hr.getString("bpm")).isEqualTo("72")
        assertThat(hr.getString("uId")).isEqualTo("1")
        val t = ApiPayloads.temperature("1", "2", 36.5f, 0)
        assertThat(t.getString("temperature_value")).isEqualTo("36.5")
        val l = ApiPayloads.location("1", "2", 120, 13.0, 100.0, 80, 1)
        assertThat(l.getString("distance")).isEqualTo("120")
        assertThat(l.getString("battery")).isEqualTo("80")
        assertThat(l.getString("status")).isEqualTo("1")
    }

    @Test
    fun `values with quotes are escaped properly`() {
        val j = ApiPayloads.heartRate("a\"b", "2", 70, 0)
        assertThat(JSONObject(j.toString()).getString("uId")).isEqualTo("a\"b")
    }

    @Test
    fun `sos payload uses lowercase uid`() {
        assertThat(ApiPayloads.sos("5").toString()).isEqualTo("""{"uid":"5"}""")
    }

    @Test
    fun `login response parsing`() {
        val ok = LoginResponseParser.parse(
            JSONObject("""{"status":"true","lat":"13.7","long":"100.5","r1":"100","r2":"500","takecare_id":"42"}"""),
            "1", "1234"
        )
        assertThat(ok.success).isTrue()
        assertThat(ok.session!!.takecareId).isEqualTo("42")
        assertThat(ok.session!!.userPin).isEqualTo("1234")

        val bad = LoginResponseParser.parse(JSONObject("""{"status":"false"}"""), "1", "0")
        assertThat(bad.success).isFalse()
        assertThat(bad.session).isNull()
    }
}
