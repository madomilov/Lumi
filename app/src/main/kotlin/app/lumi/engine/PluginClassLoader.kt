package app.lumi.engine

import android.os.Build
import dalvik.system.DelegateLastClassLoader
import dalvik.system.PathClassLoader
import java.net.URL
import java.util.Collections
import java.util.Enumeration

/**
 * Opens a plugin's code. A plugin's own classes win over Lumi's, so two plugins can carry different
 * versions of the same helper.
 *
 * From Mihon's DelegateLastClassLoaderCompat (Apache-2.0). Before Android 17, a damaged compiled
 * cache for the built-in loader could crash the app on every start, so older phones get the copy below.
 */
internal fun pluginClassLoader(path: String, parent: ClassLoader): ClassLoader =
    if (Build.VERSION.SDK_INT >= 37) {
        DelegateLastClassLoader(path, null, parent)
    } else {
        PluginFirstClassLoader(path, parent)
    }

private class PluginFirstClassLoader(path: String, parent: ClassLoader) : PathClassLoader(path, null, parent) {

    private val boot: ClassLoader? = Any::class.java.classLoader

    override fun loadClass(name: String, resolve: Boolean): Class<*> {
        findLoadedClass(name)?.let { return it }
        if (boot != null) {
            try {
                return boot.loadClass(name)
            } catch (_: ClassNotFoundException) {
            }
        }
        val notFound = try {
            return findClass(name)
        } catch (e: ClassNotFoundException) {
            e
        }
        return try {
            parent.loadClass(name)
        } catch (_: ClassNotFoundException) {
            throw notFound
        }
    }

    override fun getResource(name: String): URL? =
        boot?.getResource(name) ?: findResource(name) ?: parent?.getResource(name)

    override fun getResources(name: String): Enumeration<URL> = Collections.enumeration(
        buildList {
            boot?.getResources(name)?.let { addAll(it.toList()) }
            findResources(name)?.let { addAll(it.toList()) }
            parent?.getResources(name)?.let { addAll(it.toList()) }
        },
    )
}
