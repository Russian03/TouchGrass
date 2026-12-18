package io.github.russian03.touchgrass.core.blocking

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class UnlockWatchTest {
    private val watch = UnlockWatch()

    @Test
    fun `avisa una sola vez al acabarse el tiempo`() {
        assertThat(watch.justExpired("ig", 5_000)).isFalse()
        assertThat(watch.justExpired("ig", null)).isTrue()
        assertThat(watch.justExpired("ig", null)).isFalse()
    }

    @Test
    fun `sin desbloqueo previo no avisa`() {
        assertThat(watch.justExpired("ig", null)).isFalse()
    }

    @Test
    fun `mirar otra app no gasta el aviso`() {
        watch.justExpired("ig", 5_000)

        assertThat(watch.justExpired("tiktok", null)).isFalse()
        assertThat(watch.justExpired("ig", null)).isTrue()
    }
}
