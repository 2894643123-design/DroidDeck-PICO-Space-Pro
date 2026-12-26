package com.droiddeck.launcher.pico

import org.yaml.snakeyaml.LoaderOptions
import org.yaml.snakeyaml.Yaml
import org.yaml.snakeyaml.constructor.SafeConstructor
import java.io.InputStream
import java.nio.charset.CodingErrorAction
import java.nio.ByteBuffer

internal object PicoClashProfile {
    const val LIMIT = 1024 * 1024
    private val proxyTypes = setOf("ss","vmess","vless","trojan","http","socks5","hysteria2","tuic")
    private val unsafeKeys = setOf("path","private-key","certificate","ca","ca-str","ca-cert","interface-name","routing-mark","dialer-proxy","bind-address","detour","external-ui","external-controller")
    private val safeRulePrefixes = setOf("DOMAIN","DOMAIN-SUFFIX","DOMAIN-KEYWORD","IP-CIDR","IP-CIDR6","SRC-IP-CIDR","IP-ASN","DST-PORT","NETWORK","MATCH")
    private val allowedTop = setOf("proxies","proxy-groups","rules","mode")
    private val groupTypes = setOf("select","url-test","fallback","load-balance")
    private val groupKeys = setOf("name","type","proxies","url","interval","tolerance","strategy","lazy","timeout","max-failed-times","disable-udp","expected-status","hidden","icon","default-selected")
    private val nestedKeys = mapOf("path" to setOf("ws-opts","http-opts","h2-opts"))
    private val forbiddenProxyOptions = setOf("plugin","plugin-opts","smux","reality-opts","ech-opts","client-fingerprint") - setOf("reality-opts","client-fingerprint")

    fun read(input: InputStream, globalOnly: Boolean = false): String {
        val bytes = ByteArray(LIMIT + 1)
        var length = 0
        while (length < bytes.size) {
            val n = input.read(bytes, length, bytes.size - length)
            if (n <= 0) break
            length += n
        }
        try {
            require(length in 1..LIMIT)
            val text = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes, 0, length)).toString()
            val opts = LoaderOptions().apply {
                isAllowDuplicateKeys = false
                maxAliasesForCollections = 0
                nestingDepthLimit = 16
                codePointLimit = LIMIT
            }
            val yaml = Yaml(SafeConstructor(opts))
            val root = yaml.load<Any>(text) as? Map<*,*> ?: error("Expected mapping")
            require("proxy-providers" !in root || globalOnly)
            require("rule-providers" !in root || globalOnly)
            val profile = root.filterKeys { it in allowedTop && (!globalOnly || it == "proxies") }
            val proxies = profile["proxies"] as? List<*> ?: error("Inline proxies required")
            require(proxies.isNotEmpty() && proxies.size <= 1024)
            proxies.forEach { raw ->
                val proxy = raw as? Map<*, *> ?: error("Invalid proxy")
                require(proxy["type"] in proxyTypes && proxy["name"] is String && proxy["server"] is String)
                require(((proxy["port"] as? Number)?.toInt() ?: 0) in 1..65535)
                require(proxy.keys.none { it in forbiddenProxyOptions })
                require((proxy["name"] as String).length in 1..256)
                validateTree(proxy)
            }
            if ("proxy-groups" in profile) {
                val groups = profile["proxy-groups"] as? List<*> ?: error("Invalid groups")
                require(groups.size <= 256)
                groups.forEach { raw ->
                    val group = raw as? Map<*, *> ?: error("Invalid group")
                    require(group["type"] in groupTypes && group["name"] is String)
                    require(group.keys.all { it in groupKeys })
                    require((group["name"] as String).length in 1..256)
                    require((group["proxies"] as? List<*>)?.let { it.isNotEmpty() && it.size <= 1280 && it.all { name -> name is String } } == true)
                }
            }
            if ("rules" in profile) {
                val rules = profile["rules"] as? List<*> ?: error("Invalid rules")
                require(rules.size <= 10000 && rules.all { it is String && it.substringBefore(',').uppercase() in safeRulePrefixes })
            }
            val names = proxies.map { (it as Map<*,*>)["name"] as String }
            require(names.toSet().size == names.size && names.none { it in setOf("DIRECT","REJECT","GLOBAL","PASS","REJECT-DROP") })
            val groupList = (profile["proxy-groups"] as? List<*>)?.map { it as Map<*, *> }.orEmpty()
            val groupNames = groupList.map { it["name"] as String }
            val reserved = setOf("DIRECT","REJECT","GLOBAL","PASS","REJECT-DROP")
            require(groupNames.toSet().size == groupNames.size && groupNames.none { it in reserved || it in names })
            val choices = names.toSet() + groupNames + reserved - "GLOBAL"
            val edges = groupList.associate { it["name"] as String to (it["proxies"] as List<*>).map { name -> name as String } }
            require(edges.values.flatten().all { it in choices })
            val visiting = hashSetOf<String>()
            val visited = hashSetOf<String>()
            fun visit(name: String) {
                if (name in visited || name !in edges) return
                require(visiting.add(name))
                edges.getValue(name).forEach(::visit)
                visiting.remove(name)
                visited.add(name)
            }
            groupNames.forEach(::visit)
            val mode = if (globalOnly) "global" else profile["mode"] ?: "rule"
            require(mode == "rule" || mode == "global")
            return yaml.dump(profile + mapOf(
                "mode" to mode,
                "allow-lan" to false,
                "ipv6" to false,
                "find-process-mode" to "off",
                "log-level" to "silent",
                "dns" to mapOf("enable" to true, "ipv6" to false, "nameserver" to listOf("system")),
            ))
        } finally { bytes.fill(0) }
    }

    data class Group(val name: String, val choices: List<String>)
    fun groups(yamlText: String): List<Group> {
        val options = LoaderOptions().apply { maxAliasesForCollections = 0; codePointLimit = LIMIT * 2 }
        val root = Yaml(SafeConstructor(options)).load<Map<String, Any>>(yamlText)
        val nodes = (root["proxies"] as List<*>).map { (it as Map<*, *>)["name"] as String }
        val groups = (root["proxy-groups"] as? List<*>)?.map { it as Map<*, *> }.orEmpty()
        val selections = groups.filter { it["type"] == "select" }.map {
            val choices = (it["proxies"] as List<*>).map { name -> name as String }
            val preferred = (it["default-selected"] as? String)?.takeIf { name -> name in choices }
            Group(it["name"] as String, if (preferred != null) listOf(preferred) + choices.filterNot { name -> name == preferred } else choices)
        }
        return if (root["mode"] == "global") listOf(Group("GLOBAL", nodes + groups.map { it["name"] as String } + "DIRECT")) + selections
        else selections
    }

    private fun validateTree(value: Any?, parent: String? = null) {
        when (value) {
            is Map<*, *> -> value.forEach { (key, item) ->
                require(key is String)
                val lower = key.lowercase()
                require(lower !in unsafeKeys || parent in nestedKeys[lower].orEmpty())
                require(!lower.contains("file") && !lower.contains("script"))
                validateTree(item, lower)
            }
            is List<*> -> value.forEach { validateTree(it, parent) }
            is String, is Number, is Boolean, null -> Unit
            else -> error("Invalid value")
        }
    }
}

