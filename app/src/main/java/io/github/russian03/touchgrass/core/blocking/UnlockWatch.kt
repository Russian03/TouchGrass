package io.github.russian03.touchgrass.core.blocking

/** Avisa una sola vez cuando al desbloqueo que se estaba viendo en una app se le acaba el tiempo. */
class UnlockWatch {
    private var unlocked: String? = null

    /** [remainingMs] es lo que le queda al desbloqueo de [packageName], o `null` si no tiene ninguno. */
    fun justExpired(packageName: String, remainingMs: Long?): Boolean {
        if (remainingMs != null) {
            unlocked = packageName
            return false
        }
        if (unlocked != packageName) return false
        unlocked = null
        return true
    }
}
