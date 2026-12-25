package app.lumi.engine

import android.app.Application
import android.content.Context
import eu.kanade.tachiyomi.AppInfo
import eu.kanade.tachiyomi.network.JavaScriptEngine
import eu.kanade.tachiyomi.network.NetworkHelper
import kotlinx.serialization.json.Json
import kotlinx.serialization.protobuf.ProtoBuf
import nl.adaptivity.xmlutil.XmlDeclMode
import nl.adaptivity.xmlutil.core.XmlVersion
import nl.adaptivity.xmlutil.serialization.XML
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.addSingleton
import uy.kohesive.injekt.api.addSingletonFactory

/**
 * Hands plugins the things they ask Mihon for: the app, the web client and the readers for common
 * formats. The settings are the same as in Mihon v0.21.3, because plugins count on them.
 */
object PluginHost {
    fun start(app: Application, network: NetworkHelper, versionCode: Int, versionName: String) {
        AppInfo.init(versionCode, versionName)
        with(Injekt) {
            addSingleton(app)
            addSingleton<Context>(app)
            addSingleton(network)
            addSingletonFactory { JavaScriptEngine(app) }
            addSingletonFactory<Json> {
                Json {
                    ignoreUnknownKeys = true
                    explicitNulls = false
                }
            }
            addSingletonFactory<ProtoBuf> { ProtoBuf }
            addSingletonFactory<XML> {
                XML.v1 {
                    policy {
                        ignoreUnknownChildren()
                        autoPolymorphic = true
                    }
                    xmlDeclMode = XmlDeclMode.Charset
                    xmlVersion = XmlVersion.XML10
                    setIndent(2)
                }
            }
        }
    }
}
