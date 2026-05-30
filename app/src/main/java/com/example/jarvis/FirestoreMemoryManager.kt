package com.example.jarvis

import android.content.Context
import android.provider.Settings
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions

class FirestoreMemoryManager(context: Context) {
    private val db = FirebaseFirestore.getInstance()
    
    // Get unique device ID to differentiate user memory documents in Firestore
    private val deviceId: String = Settings.Secure.getString(
        context.contentResolver,
        Settings.Secure.ANDROID_ID
    ) ?: "default_user"
    
    private val docRef = db.collection("memory").document(deviceId)
    
    // In-memory cache of learned facts
    private val cachedFacts = mutableMapOf<String, String>()

    fun loadMemory(onComplete: (Map<String, String>) -> Unit) {
        docRef.get()
            .addOnSuccessListener { document ->
                if (document != null && document.exists()) {
                    val data = document.data
                    cachedFacts.clear()
                    data?.forEach { (key, value) ->
                        cachedFacts[key] = value.toString()
                    }
                }
                onComplete(cachedFacts)
            }
            .addOnFailureListener { exception ->
                exception.printStackTrace()
                // Return whatever is in cache (or empty map) on failure
                onComplete(cachedFacts)
            }
    }

    fun saveFact(key: String, value: String, onComplete: (() -> Unit)? = null) {
        val cleanKey = key.trim().lowercase().replace(" ", "_")
        cachedFacts[cleanKey] = value
        
        // Save/merge this single key-value into Firestore
        docRef.set(mapOf(cleanKey to value), SetOptions.merge())
            .addOnSuccessListener {
                onComplete?.invoke()
            }
            .addOnFailureListener { exception ->
                exception.printStackTrace()
                onComplete?.invoke()
            }
    }

    fun getFactsContextString(): String {
        if (cachedFacts.isEmpty()) {
            return "You have no prior memory facts saved about the user yet. Feel free to ask the user's name or preferences and save them."
        }
        val sb = StringBuilder("You remember the following facts about the user:\n")
        cachedFacts.forEach { (k, v) ->
            val formattedKey = k.replace("_", " ").replaceFirstChar { it.uppercase() }
            sb.append("- $formattedKey: $v\n")
        }
        return sb.toString()
    }
    
    fun getCachedFacts(): Map<String, String> = cachedFacts

    fun clearMemory(onComplete: (() -> Unit)? = null) {
        cachedFacts.clear()
        docRef.delete()
            .addOnSuccessListener {
                onComplete?.invoke()
            }
            .addOnFailureListener { exception ->
                exception.printStackTrace()
                onComplete?.invoke()
            }
    }
}
