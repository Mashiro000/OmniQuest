package com.shilapi.xcertplay

import android.content.Context
import android.util.Base64
import com.shilapi.xcertplay.airplay.AirPlayIdentity
import com.shilapi.xcertplay.airplay.PairingStore
import com.shilapi.xcertplay.transport.LockdownPairRecord
import java.security.MessageDigest

/**
 * 精简版 CarPlay 配对与身份持久化存储（仅保留 Ed25519 密钥、配对记录与 Lockdown 记录）。
 */
object AirPlayPersistence {
    private const val PREFS = "omniquest_carplay_pairings"
    private const val KEY_IDENT_PRIV = "identity_priv"
    private const val KEY_IDENT_PUB = "identity_pub"
    private const val KEY_IDENT_ID = "identity_id"
    private const val KEY_PAIRING_IDS = "pairing_ids"
    private const val KEY_LOCKDOWN_IDS = "lockdown_ids"

    fun loadOrCreateIdentity(context: Context): AirPlayIdentity {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val priv = prefs.getString(KEY_IDENT_PRIV, null)
        val pub = prefs.getString(KEY_IDENT_PUB, null)
        val pid = prefs.getString(KEY_IDENT_ID, null)
        if (!priv.isNullOrBlank() && !pub.isNullOrBlank() && !pid.isNullOrBlank()) {
            runCatching {
                return AirPlayIdentity(
                    privateKey = Base64.decode(priv, Base64.NO_WRAP),
                    publicKey = Base64.decode(pub, Base64.NO_WRAP),
                    pairingId = pid
                )
            }
        }
        val created = AirPlayIdentity.generate()
        prefs.edit()
            .putString(KEY_IDENT_PRIV, Base64.encodeToString(created.privateKey, Base64.NO_WRAP))
            .putString(KEY_IDENT_PUB, Base64.encodeToString(created.publicKey, Base64.NO_WRAP))
            .putString(KEY_IDENT_ID, created.pairingId)
            .apply()
        return created
    }

    fun loadPairings(context: Context, onSave: (String, ByteArray) -> Unit): PairingStore {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val store = PairingStore(onSave = null)
        val ids = prefs.getStringSet(KEY_PAIRING_IDS, emptySet()).orEmpty()
        for (id in ids) {
            val raw = prefs.getString("pair.$id", null) ?: continue
            runCatching {
                store.save(id, Base64.decode(raw, Base64.NO_WRAP))
            }
        }
        return PairingStore(onSave = onSave).also { target ->
            for (id in ids) {
                store.get(id)?.let { key -> target.save(id, key) }
            }
        }
    }

    fun savePairing(context: Context, id: String, publicKey: ByteArray) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val ids = prefs.getStringSet(KEY_PAIRING_IDS, emptySet()).orEmpty().toMutableSet()
        ids.add(id)
        prefs.edit()
            .putStringSet(KEY_PAIRING_IDS, ids)
            .putString("pair.$id", Base64.encodeToString(publicKey, Base64.NO_WRAP))
            .apply()
    }

    private fun recordId(devicePublicKey: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(devicePublicKey)
            .take(8).joinToString("") { "%02x".format(it) }

    fun saveLockdownRecord(context: Context, record: LockdownPairRecord) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val id = recordId(record.devicePublicKeyPem)
        val ids = prefs.getStringSet(KEY_LOCKDOWN_IDS, emptySet()).orEmpty().toMutableSet()
        ids.add(id)
        prefs.edit()
            .putStringSet(KEY_LOCKDOWN_IDS, ids)
            .putString("ld.latest", id)
            .putString("ld.$id.hostId", record.hostId)
            .putString("ld.$id.systemBuid", record.systemBuid)
            .putString("ld.$id.wifiMac", record.wifiMacAddress)
            .putString("ld.$id.devPub", Base64.encodeToString(record.devicePublicKeyPem, Base64.NO_WRAP))
            .putString("ld.$id.devCert", Base64.encodeToString(record.deviceCertificatePem, Base64.NO_WRAP))
            .putString("ld.$id.hostPriv", Base64.encodeToString(record.hostPrivateKeyPem, Base64.NO_WRAP))
            .putString("ld.$id.hostCert", Base64.encodeToString(record.hostCertificatePem, Base64.NO_WRAP))
            .putString("ld.$id.rootPriv", Base64.encodeToString(record.rootPrivateKeyPem, Base64.NO_WRAP))
            .putString("ld.$id.rootCert", Base64.encodeToString(record.rootCertificatePem, Base64.NO_WRAP))
            .apply()
    }

    fun loadLockdownRecord(context: Context, devicePublicKey: ByteArray): LockdownPairRecord? =
        loadLockdownById(context, recordId(devicePublicKey))

    fun loadNewestLockdownRecord(context: Context): LockdownPairRecord? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val latest = prefs.getString("ld.latest", null) ?: return null
        return loadLockdownById(context, latest)
    }

    fun clearLockdownRecord(context: Context, devicePublicKey: ByteArray) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val id = recordId(devicePublicKey)
        val ids = prefs.getStringSet(KEY_LOCKDOWN_IDS, emptySet()).orEmpty().toMutableSet()
        ids.remove(id)
        prefs.edit().putStringSet(KEY_LOCKDOWN_IDS, ids).apply()
    }

    private fun loadLockdownById(context: Context, id: String): LockdownPairRecord? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        fun dec(k: String): ByteArray? = prefs.getString("ld.$id.$k", null)?.let { Base64.decode(it, Base64.NO_WRAP) }
        return runCatching {
            LockdownPairRecord.restore(
                hostId = prefs.getString("ld.$id.hostId", null) ?: return null,
                systemBuid = prefs.getString("ld.$id.systemBuid", null) ?: return null,
                wifiMacAddress = prefs.getString("ld.$id.wifiMac", null) ?: return null,
                devicePublicKeyPem = dec("devPub") ?: return null,
                deviceCertificatePem = dec("devCert") ?: return null,
                hostPrivateKeyPem = dec("hostPriv") ?: return null,
                hostCertificatePem = dec("hostCert") ?: return null,
                rootPrivateKeyPem = dec("rootPriv") ?: return null,
                rootCertificatePem = dec("rootCert") ?: return null
            )
        }.getOrNull()
    }
}
