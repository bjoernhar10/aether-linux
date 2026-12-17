package org.aetherlinux.instance

import java.io.File
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import org.aetherlinux.core.DispatcherProvider

interface InstanceRepository {
    val instances: StateFlow<List<Instance>>
    suspend fun load()
    suspend fun create(name: String, sourceId: String, config: InstanceConfig = InstanceConfig()): Instance
    suspend fun rename(id: String, name: String)
    suspend fun updateState(id: String, state: InstanceState)
    suspend fun update(id: String, transform: (Instance) -> Instance)
    suspend fun remove(id: String)
}

/**
 * Speichert Instanz-Metadaten als JSON. Schreibvorgänge sind atomar
 * (temporäre Datei + rename), damit ein Absturz keine halbe Datei hinterlässt.
 */
class FileInstanceRepository(
    private val file: File,
    private val dispatchers: DispatcherProvider,
    private val clock: () -> Long = System::currentTimeMillis,
) : InstanceRepository {

    @Serializable
    private data class Store(val version: Int = 1, val instances: List<Instance> = emptyList())

    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true }
    private val mutex = Mutex()
    private val _instances = MutableStateFlow<List<Instance>>(emptyList())
    override val instances: StateFlow<List<Instance>> = _instances.asStateFlow()

    override suspend fun load() = mutex.withLock {
        _instances.value = withContext(dispatchers.io) {
            if (!file.isFile) return@withContext emptyList()
            try {
                json.decodeFromString(Store.serializer(), file.readText()).instances
            } catch (e: SerializationException) {
                throw IOException("instance store is corrupt: ${file.path}", e)
            } catch (e: IllegalArgumentException) {
                throw IOException("instance store contains invalid data: ${file.path}", e)
            }
        }
    }

    override suspend fun create(name: String, sourceId: String, config: InstanceConfig): Instance = mutex.withLock {
        require(config.isValid) { "invalid configuration" }
        val current = _instances.value
        val instance = Instance(
            id = Instance.deriveId(name, current.mapTo(HashSet()) { it.id }),
            name = name.trim(),
            sourceId = sourceId,
            createdAtMillis = clock(),
            config = config,
        )
        persist(current + instance)
        instance
    }

    override suspend fun updateState(id: String, state: InstanceState) = mutex.withLock {
        val current = _instances.value
        require(current.any { it.id == id }) { "unknown instance: $id" }
        persist(current.map { if (it.id == id) it.copy(state = state) else it })
    }

    override suspend fun update(id: String, transform: (Instance) -> Instance) = mutex.withLock {
        val current = _instances.value
        require(current.any { it.id == id }) { "unknown instance: $id" }
        persist(current.map { if (it.id == id) transform(it).also { n -> require(n.id == id) { "id must not change" } } else it })
    }

    override suspend fun rename(id: String, name: String) {
        val trimmed = name.trim()
        require(Instance.isValidName(trimmed)) { "invalid instance name" }
        update(id) { it.copy(name = trimmed) }
    }

    override suspend fun remove(id: String) = mutex.withLock {
        persist(_instances.value.filterNot { it.id == id })
    }

    private suspend fun persist(list: List<Instance>) {
        withContext(dispatchers.io) {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(json.encodeToString(Store.serializer(), Store(instances = list)))
            if (!tmp.renameTo(file)) {
                tmp.delete()
                throw IOException("could not replace ${file.path}")
            }
        }
        _instances.value = list
    }
}
