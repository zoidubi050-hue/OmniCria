package com.example.ai

import com.example.data.ProjectFileEntity
import java.util.Locale

enum class CheckSeverity {
    PASS,
    WARN,
    FAIL,
}

data class AndroidCheckItem(
    val category: String,
    val title: String,
    val detail: String,
    val severity: CheckSeverity,
)

data class AndroidValidationReport(
    val isAndroidProject: Boolean,
    val score: Int,
    val checks: List<AndroidCheckItem>,
    val criticalIssues: List<String>,
    val warnings: List<String>,
) {
    val hasActionableIssues: Boolean get() = criticalIssues.isNotEmpty() || warnings.isNotEmpty()
    val passCount: Int get() = checks.count { it.severity == CheckSeverity.PASS }
    val failCount: Int get() = checks.count { it.severity == CheckSeverity.FAIL }
    val warnCount: Int get() = checks.count { it.severity == CheckSeverity.WARN }

    fun toPromptReport(): String = buildString {
        appendLine("=== RELATÓRIO DE PRONTIDÃO ANDROID / APK (Score: $score/100) ===")
        appendLine("Aprovados: $passCount | Alertas: $warnCount | Falhas críticas: $failCount")
        if (criticalIssues.isNotEmpty()) {
            appendLine()
            appendLine("FALHAS CRÍTICAS (corrigir imediatamente para compilar APK):")
            criticalIssues.take(20).forEach { appendLine("- [FAIL] $it") }
        }
        if (warnings.isNotEmpty()) {
            appendLine()
            appendLine("ALERTAS DE COMPATIBILIDADE / QUALIDADE:")
            warnings.take(15).forEach { appendLine("- [WARN] $it") }
        }
    }.trim()
}

/**
 * Deterministic cross-file validator for generated Android (Kotlin / Jetpack Compose / Gradle) projects.
 * Catches real compilation blockers before the user exports the ZIP to Android Studio / Gradle.
 */
object AndroidProjectValidator {

    private val CORE_MATERIAL_ICONS = setOf(
        "Add", "AccountBox", "AccountCircle", "ArrowBack", "ArrowDropDown", "ArrowForward",
        "Build", "Call", "Check", "CheckCircle", "Clear", "Close", "Create", "DateRange",
        "Delete", "Done", "Edit", "Email", "ExitToApp", "Face", "Favorite", "FavoriteBorder",
        "Home", "Info", "KeyboardArrowDown", "KeyboardArrowLeft", "KeyboardArrowRight",
        "KeyboardArrowUp", "List", "LocationOn", "Lock", "MailOutline", "Menu", "MoreVert",
        "Notifications", "Person", "Phone", "Place", "PlayArrow", "Refresh", "Search",
        "Send", "Settings", "Share", "ShoppingCart", "Star", "ThumbUp", "Warning",
    )

    private val EXPERIMENTAL_M3_APIS = listOf(
        "ModalBottomSheet", "TopAppBar", "CenterAlignedTopAppBar", "MediumTopAppBar",
        "LargeTopAppBar", "SegmentedButton", "SingleChoiceSegmentedButtonRow",
        "MultiChoiceSegmentedButtonRow", "DatePickerDialog", "TimePicker",
        "TooltipBox", "SwipeToDismissBox", "HorizontalMultiBrowseCarousel",
    )

    fun isAndroidProject(files: List<ProjectFileEntity>): Boolean {
        if (files.isEmpty()) return false
        return files.any { f ->
            val lower = f.relativePath.lowercase(Locale.ROOT)
            lower.endsWith("androidmanifest.xml") ||
                lower == "app/build.gradle.kts" ||
                lower == "app/build.gradle"
        }
    }

    fun validate(files: List<ProjectFileEntity>): AndroidValidationReport {
        if (!isAndroidProject(files)) {
            return AndroidValidationReport(
                isAndroidProject = false,
                score = 0,
                checks = emptyList(),
                criticalIssues = emptyList(),
                warnings = emptyList(),
            )
        }

        val checks = mutableListOf<AndroidCheckItem>()
        val fails = mutableListOf<String>()
        val warns = mutableListOf<String>()
        val byLowerPath = files.associateBy { it.relativePath.lowercase(Locale.ROOT) }
        val lowerPaths = byLowerPath.keys

        fun addPass(category: String, title: String, detail: String) {
            checks.add(AndroidCheckItem(category, title, detail, CheckSeverity.PASS))
        }

        fun addWarn(category: String, title: String, detail: String) {
            checks.add(AndroidCheckItem(category, title, detail, CheckSeverity.WARN))
            warns.add("$title: $detail")
        }

        fun addFail(category: String, title: String, detail: String) {
            checks.add(AndroidCheckItem(category, title, detail, CheckSeverity.FAIL))
            fails.add("$title: $detail")
        }

        // 1. Required Gradle & Android project skeleton
        val requiredFiles = listOf(
            "settings.gradle.kts" to "settings.gradle",
            "build.gradle.kts" to "build.gradle",
            "app/build.gradle.kts" to "app/build.gradle",
        )
        val missingGradle = requiredFiles.filter { (kts, groovy) ->
            lowerPaths.none { it == kts || it == groovy || it.endsWith("/$kts") || it.endsWith("/$groovy") }
        }.map { it.first }

        if (missingGradle.isEmpty()) {
            addPass("Gradle", "Estrutura Gradle", "settings, root e app build scripts presentes.")
        } else {
            addFail("Gradle", "Arquivos Gradle ausentes", missingGradle.joinToString(", "))
        }

        val gradleProps = files.firstOrNull { it.relativePath.lowercase(Locale.ROOT).endsWith("gradle.properties") }
        if (gradleProps != null) {
            if (gradleProps.content.contains("android.useAndroidX=true")) {
                addPass("Gradle", "gradle.properties", "AndroidX habilitado corretamente.")
            } else {
                addFail("Gradle", "android.useAndroidX ausente", "Inclua `android.useAndroidX=true` em gradle.properties.")
            }
        } else {
            addWarn("Gradle", "gradle.properties ausente", "Recomendado incluir `android.useAndroidX=true` e `android.nonTransitiveRClass=true`.")
        }

        // 2. Version Catalog (libs.versions.toml) <-> Gradle alias verification
        val tomlFile = files.firstOrNull { it.relativePath.lowercase(Locale.ROOT).endsWith("libs.versions.toml") }
        val appGradle = files.firstOrNull {
            val l = it.relativePath.lowercase(Locale.ROOT)
            l == "app/build.gradle.kts" || l.endsWith("/app/build.gradle.kts")
        }
        val rootGradle = files.firstOrNull {
            val l = it.relativePath.lowercase(Locale.ROOT)
            l == "build.gradle.kts"
        }

        val kotlinVersion = if (tomlFile != null) {
            val parsed = parseVersionCatalog(tomlFile.content)
            // Verify version.ref references inside TOML
            val missingRefs = parsed.versionRefsUsed.filterNot { it in parsed.versions.keys }
            if (missingRefs.isNotEmpty()) {
                addFail("TOML", "version.ref ausente em libs.versions.toml", missingRefs.joinToString(", "))
            }

            // Check aliases referenced in root/app build.gradle.kts
            val gradleCombined = listOfNotNull(rootGradle?.content, appGradle?.content).joinToString("\n")
            val usedPluginAliases = Regex("""alias\(\s*libs\.plugins\.([a-zA-Z0-9_.]+)\s*\)""")
                .findAll(gradleCombined).map { it.groupValues[1] }.toSet()
            val missingPlugins = usedPluginAliases.filterNot { it in parsed.pluginAliases }
            if (missingPlugins.isNotEmpty()) {
                addFail(
                    "TOML",
                    "Alias de plugin inexistente",
                    "libs.plugins.${missingPlugins.joinToString(", libs.plugins.")} não declarado em [plugins].",
                )
            }

            val usedLibAliases = Regex("""\blibs\.(?!plugins\.|versions\.|bundles\.)([a-zA-Z0-9_.]+)""")
                .findAll(gradleCombined).map { it.groupValues[1] }.toSet()
            val missingLibs = usedLibAliases.filterNot { alias ->
                alias in parsed.libraryAliases ||
                    parsed.libraryAliases.any { it.startsWith("$alias.") }
            }
            if (missingLibs.isNotEmpty()) {
                addFail(
                    "TOML",
                    "Alias de biblioteca inexistente",
                    "libs.${missingLibs.take(6).joinToString(", libs.")} não encontrado em [libraries].",
                )
            } else if (usedLibAliases.isNotEmpty()) {
                addPass("TOML", "Catálogo libs.versions.toml", "Todos os ${usedLibAliases.size} aliases Gradle conferidos.")
            }

            parsed.versions["kotlin"]
        } else {
            addWarn("TOML", "Catálogo ausente", "Sem gradle/libs.versions.toml (build depende de strings diretas).")
            null
        }

        // 3. Kotlin 2.0+ Compose Compiler plugin & JVM alignment
        val usesCompose = (appGradle?.content?.contains("compose = true") == true) ||
            files.any { it.content.contains("@Composable") }
        if (usesCompose && appGradle != null) {
            val isKotlin2Plus = kotlinVersion?.trim()?.startsWith("2.") == true
            val hasComposePlugin = appGradle.content.contains("compose") &&
                (appGradle.content.contains("kotlin.compose") ||
                    appGradle.content.contains("kotlin-compose") ||
                    appGradle.content.contains("compose.compiler"))
            if (isKotlin2Plus && !hasComposePlugin) {
                addFail(
                    "Gradle",
                    "Plugin Compose Compiler ausente",
                    "Kotlin $kotlinVersion exige o plugin `org.jetbrains.kotlin.plugin.compose` em libs.versions.toml e app/build.gradle.kts.",
                )
            } else if (isKotlin2Plus) {
                addPass("Gradle", "Compose Compiler (Kotlin 2.x)", "Plugin oficial aplicado.")
            }

            val javaCompat = Regex("""sourceCompatibility\s*=\s*JavaVersion\.VERSION_(\d+)""")
                .find(appGradle.content)?.groupValues?.get(1)
            val jvmTarget = Regex("""jvmTarget\s*=\s*["'](\d+)["']""")
                .find(appGradle.content)?.groupValues?.get(1)
                ?: Regex("""JvmTarget\.JVM_(\d+)""").find(appGradle.content)?.groupValues?.get(1)
            if (javaCompat != null && jvmTarget != null && javaCompat != jvmTarget) {
                addFail(
                    "Gradle",
                    "Incompatibilidade Java / JVM Target",
                    "sourceCompatibility=VERSION_$javaCompat diverge de jvmTarget=$jvmTarget em app/build.gradle.kts.",
                )
            } else if (javaCompat != null && jvmTarget != null) {
                addPass("Gradle", "Alinhamento JVM", "Java $javaCompat e Kotlin jvmTarget $jvmTarget alinhados.")
            }
        }

        if (appGradle != null) {
            val minSdk = Regex("""minSdk\s*(?:=\s*|\s+)(\d+)""").find(appGradle.content)?.groupValues?.get(1)?.toIntOrNull()
            val targetSdk = Regex("""targetSdk\s*(?:=\s*|\s+)(\d+)""").find(appGradle.content)?.groupValues?.get(1)?.toIntOrNull()
            val compileSdk = Regex("""compileSdk\s*(?:=\s*|\s+)(\d+)""").find(appGradle.content)?.groupValues?.get(1)?.toIntOrNull()
            if (minSdk != null && targetSdk != null && targetSdk < minSdk) {
                addFail("Gradle", "targetSdk menor que minSdk", "targetSdk ($targetSdk) não pode ser menor que minSdk ($minSdk).")
            }
            if (compileSdk != null && targetSdk != null && compileSdk < targetSdk) {
                addFail("Gradle", "compileSdk menor que targetSdk", "compileSdk ($compileSdk) deve ser >= targetSdk ($targetSdk).")
            }
        }

        // 4. Collect XML resources
        val xmlStrings = mutableSetOf<String>()
        val xmlColors = mutableSetOf<String>()
        val xmlStyles = mutableSetOf<String>()
        val xmlDrawables = mutableSetOf<String>()
        val xmlMipmaps = mutableSetOf<String>()
        val xmlFiles = mutableSetOf<String>()

        files.forEach { f ->
            val lower = f.relativePath.lowercase(Locale.ROOT)
            when {
                lower.contains("/res/values/") && lower.endsWith(".xml") -> {
                    Regex("""<string\s+name="([^"]+)"""").findAll(f.content).forEach { xmlStrings.add(it.groupValues[1]) }
                    Regex("""<color\s+name="([^"]+)"""").findAll(f.content).forEach { xmlColors.add(it.groupValues[1]) }
                    Regex("""<style\s+name="([^"]+)"""").findAll(f.content).forEach { xmlStyles.add(it.groupValues[1]) }
                }
                lower.contains("/res/drawable") -> {
                    val base = f.relativePath.substringAfterLast('/').substringBeforeLast('.')
                    if (base.isNotEmpty()) xmlDrawables.add(base)
                }
                lower.contains("/res/mipmap") -> {
                    val base = f.relativePath.substringAfterLast('/').substringBeforeLast('.')
                    if (base.isNotEmpty()) xmlMipmaps.add(base)
                }
                lower.contains("/res/xml/") && lower.endsWith(".xml") -> {
                    val base = f.relativePath.substringAfterLast('/').substringBeforeLast('.')
                    if (base.isNotEmpty()) xmlFiles.add(base)
                }
            }
        }

        // 5. AndroidManifest.xml integrity checks
        val manifest = files.firstOrNull { it.relativePath.lowercase(Locale.ROOT).endsWith("androidmanifest.xml") }
        val appNamespace = appGradle?.content?.let {
            Regex("""namespace\s*=\s*["']([^"']+)["']""").find(it)?.groupValues?.get(1)
        }
        val kotlinSources = files.filter {
            val l = it.relativePath.lowercase(Locale.ROOT)
            l.endsWith(".kt") || l.endsWith(".java")
        }

        if (manifest != null) {
            // Check Activities, Services, Receivers exist
            val components = Regex("""android:name="\.?([A-Za-z0-9_.]+(?:Activity|Service|Receiver|Application))"""")
                .findAll(manifest.content)
                .map { it.groupValues[1].substringAfterLast('.') }
                .distinct()
                .toList()
            val missingComponents = components.filter { comp ->
                kotlinSources.none { src ->
                    src.relativePath.substringAfterLast('/').substringBeforeLast('.').equals(comp, ignoreCase = true) ||
                        src.content.contains("class $comp")
                }
            }
            if (missingComponents.isNotEmpty()) {
                addFail(
                    "Manifest",
                    "Componente ausente",
                    "AndroidManifest.xml declara ${missingComponents.joinToString(", ")} sem classe correspondente.",
                )
            } else if (components.isNotEmpty()) {
                addPass("Manifest", "Componentes do Manifest", "${components.size} componente(s) verificado(s).")
            }

            // Check launcher icons
            val iconRefs = Regex("""android:(?:round)?[Ii]con="@(mipmap|drawable)/([a-zA-Z0-9_]+)"""")
                .findAll(manifest.content)
                .map { it.groupValues[1] to it.groupValues[2] }
                .distinct()
                .toList()
            val missingIcons = iconRefs.filter { (type, name) ->
                if (type == "mipmap") name !in xmlMipmaps else name !in xmlDrawables
            }
            if (missingIcons.isNotEmpty()) {
                addFail(
                    "Ícones",
                    "Ícone de app ausente",
                    "AndroidManifest.xml referencia ${missingIcons.joinToString { "@${it.first}/${it.second}" }} sem arquivo correspondente.",
                )
            } else if (iconRefs.isNotEmpty()) {
                addPass("Ícones", "Ícone adaptativo", "Recursos de ícone encontrados.")
            }

            // Check manifest @string and @style and @xml refs
            Regex("""@string/([a-zA-Z0-9_]+)""").findAll(manifest.content).map { it.groupValues[1] }.distinct().forEach { key ->
                if (key !in xmlStrings) {
                    addFail("Recursos", "String do Manifest ausente", "@string/$key não definido em res/values/strings.xml.")
                }
            }
            Regex("""@style/([a-zA-Z0-9_.]+)""").findAll(manifest.content).map { it.groupValues[1] }.distinct().forEach { style ->
                if (!style.startsWith("Theme.Material") && !style.startsWith("Theme.AppCompat") &&
                    !style.startsWith("android:") && style !in xmlStyles
                ) {
                    addFail("Recursos", "Tema do Manifest ausente", "@style/$style não definido em res/values/themes.xml.")
                }
            }
            Regex("""@xml/([a-zA-Z0-9_]+)""").findAll(manifest.content).map { it.groupValues[1] }.distinct().forEach { xmlName ->
                if (xmlName !in xmlFiles) {
                    addFail("Recursos", "XML do Manifest ausente", "@xml/$xmlName não encontrado em res/xml/.")
                }
            }
            Regex("""<(?:service|receiver)\b[\s\S]{0,420}?(?:/>|</(?:service|receiver)>)""", RegexOption.IGNORE_CASE)
                .findAll(manifest.content)
                .forEach { m ->
                    val tag = m.value
                    if (tag.contains("android:exported=\"true\"") &&
                        !tag.contains("android:permission=") &&
                        !tag.contains("ACTION_BOOT_COMPLETED")
                    ) {
                        val compName = Regex("""android:name="([^"]+)"""").find(tag)?.groupValues?.get(1) ?: "componente"
                        addWarn(
                            "Segurança",
                            "Componente exportado sem permissão",
                            "$compName tem android:exported=\"true\" sem android:permission; use exported=\"false\" se for interno.",
                        )
                    }
                }
        } else {
            addFail("Manifest", "AndroidManifest.xml ausente", "Todo app Android requer app/src/main/AndroidManifest.xml.")
        }

        // 6. Kotlin/Java package vs folder path & Resource references
        val packageMismatches = mutableListOf<String>()
        val missingRStrings = mutableSetOf<String>()
        val missingRColors = mutableSetOf<String>()
        val missingRDrawables = mutableSetOf<String>()
        val missingOptIns = mutableListOf<String>()
        var usesExtendedIcons = false

        // Search files individually. Never duplicate a whole generated Android project in memory.
        val annotationCodegenRegex = Regex("""@(?:Dao|Database|HiltViewModel|AndroidEntryPoint)\\b""")
        val usesAnnotationCodegen = kotlinSources.any { annotationCodegenRegex.containsMatchIn(it.content) }
        val networkMarkers = listOf("retrofit2", "okhttp3", "io.ktor", "coil", "HttpURLConnection", "Firebase")
        val usesNetwork = kotlinSources.any { src -> networkMarkers.any { marker -> src.content.contains(marker) } }
        val hasEdgeToEdge = kotlinSources.any { it.content.contains("enableEdgeToEdge") }

        kotlinSources.forEach { src ->
            val pathNorm = src.relativePath.replace('\\', '/')
            val javaIdx = pathNorm.indexOf("/src/main/java/").takeIf { it >= 0 }?.plus("/src/main/java/".length)
                ?: pathNorm.indexOf("/src/main/kotlin/").takeIf { it >= 0 }?.plus("/src/main/kotlin/".length)
            if (javaIdx != null) {
                val expectedPkg = pathNorm.substring(javaIdx).substringBeforeLast('/', "").replace('/', '.')
                val declaredPkg = Regex("""^\s*package\s+([a-zA-Z0-9_.]+)""", RegexOption.MULTILINE)
                    .find(src.content)?.groupValues?.get(1)
                if (declaredPkg == null && expectedPkg.isNotEmpty()) {
                    packageMismatches.add("${src.relativePath} (falta package $expectedPkg)")
                } else if (declaredPkg != null && expectedPkg.isNotEmpty() && declaredPkg != expectedPkg) {
                    packageMismatches.add("${src.relativePath} (package=$declaredPkg vs pasta=$expectedPkg)")
                }
            }

            if (xmlStrings.isNotEmpty()) {
                Regex("""R\.string\.([a-zA-Z0-9_]+)""").findAll(src.content).forEach {
                    val key = it.groupValues[1]
                    if (key !in xmlStrings) missingRStrings.add("$key (${src.relativePath.substringAfterLast('/')})")
                }
            }
            if (xmlColors.isNotEmpty()) {
                Regex("""R\.color\.([a-zA-Z0-9_]+)""").findAll(src.content).forEach {
                    val key = it.groupValues[1]
                    if (key !in xmlColors) missingRColors.add("$key (${src.relativePath.substringAfterLast('/')})")
                }
            }
            Regex("""R\.drawable\.([a-zA-Z0-9_]+)""").findAll(src.content).forEach {
                val key = it.groupValues[1]
                if (key !in xmlDrawables) missingRDrawables.add("$key (${src.relativePath.substringAfterLast('/')})")
            }

            // Detect non-core Material icons
            Regex("""Icons\.(?:Outlined|Rounded|Filled|Sharp|TwoTone|AutoMirrored\.Outlined|AutoMirrored\.Rounded|AutoMirrored\.Filled)\.([A-Za-z0-9_]+)""")
                .findAll(src.content)
                .forEach { m ->
                    if (m.groupValues[1] !in CORE_MATERIAL_ICONS) {
                        usesExtendedIcons = true
                    }
                }

            // Detect experimental M3 APIs without OptIn
            val hasM3OptIn = src.content.contains("ExperimentalMaterial3Api")
            if (!hasM3OptIn && EXPERIMENTAL_M3_APIS.any { api -> Regex("""\b$api\s*\(""").containsMatchIn(src.content) }) {
                missingOptIns.add(src.relativePath.substringAfterLast('/'))
            }
        }

        if (packageMismatches.isNotEmpty()) {
            addWarn("Pacotes", "Divergência package/pasta", packageMismatches.take(4).joinToString("; "))
        } else if (kotlinSources.isNotEmpty()) {
            addPass("Pacotes", "Pacotes Kotlin/Java", "${kotlinSources.size} arquivo(s) alinhado(s) às pastas.")
        }

        if (missingRStrings.isNotEmpty()) {
            addFail("Recursos", "R.string ausente em XML", missingRStrings.take(6).joinToString(", "))
        }
        if (missingRColors.isNotEmpty()) {
            addFail("Recursos", "R.color ausente em XML", missingRColors.take(6).joinToString(", "))
        }
        if (missingRDrawables.isNotEmpty()) {
            addFail("Recursos", "R.drawable ausente", missingRDrawables.take(6).joinToString(", "))
        }
        if (missingRStrings.isEmpty() && missingRColors.isEmpty() && missingRDrawables.isEmpty() && xmlStrings.isNotEmpty()) {
            addPass("Recursos", "Recursos XML", "Referências R.string, R.color e R.drawable consistentes.")
        }

        // 7. Extended Material Icons dependency check
        if (usesExtendedIcons) {
            val hasIconsExt = (tomlFile?.content?.contains("material-icons-extended") == true) ||
                (appGradle?.content?.contains("material-icons-extended") == true) ||
                (appGradle?.content?.contains("icons.extended") == true)
            if (!hasIconsExt) {
                addFail(
                    "Dependências",
                    "material-icons-extended ausente",
                    "O código usa ícones estendidos (Icons.Outlined/Rounded.*) sem `material-icons-extended` no Gradle/TOML.",
                )
            } else {
                addPass("Dependências", "Ícones estendidos", "material-icons-extended declarado.")
            }
        }

        // 7b. KSP plugin check when Room or Hilt annotations are used
        if (usesAnnotationCodegen && appGradle != null) {
            val hasKspOrKapt = appGradle.content.contains("ksp") || appGradle.content.contains("kapt")
            if (!hasKspOrKapt) {
                addFail(
                    "Gradle",
                    "Plugin KSP ausente para anotações",
                    "O código usa Room/Hilt (@Dao, @Database ou @HiltViewModel), mas o plugin KSP não está aplicado em app/build.gradle.kts.",
                )
            } else {
                addPass("Gradle", "Processador KSP/KAPT", "Plugin configurado para Room/Hilt.")
            }
        }

        // 8. Experimental Material 3 OptIn warning
        if (missingOptIns.isNotEmpty()) {
            addWarn(
                "Compose",
                "Falta @OptIn(ExperimentalMaterial3Api::class)",
                "Verifique: ${missingOptIns.distinct().take(5).joinToString(", ")}.",
            )
        }

        // 9. INTERNET permission check when networking/Coil/Ktor/Retrofit used
        if (usesNetwork && manifest != null) {
            if (!manifest.content.contains("android.permission.INTERNET")) {
                addFail(
                    "Permissões",
                    "Permissão INTERNET ausente",
                    "O app usa rede/Firebase/Coil/Retrofit mas não declara `<uses-permission android:name=\"android.permission.INTERNET\" />`.",
                )
            } else {
                addPass("Permissões", "Permissão INTERNET", "Declarada no Manifest.")
            }
        }

        // 10. Edge-to-edge & namespace hygiene
        if (usesCompose && kotlinSources.isNotEmpty()) {
            if (hasEdgeToEdge) {
                addPass("UI", "Edge-to-Edge", "enableEdgeToEdge() configurado.")
            } else {
                addWarn("UI", "Edge-to-Edge ausente", "Recomendado chamar `enableEdgeToEdge()` na MainActivity.")
            }
        }
        if (appNamespace != null && manifest != null && manifest.content.contains("package=")) {
            addWarn("Manifest", "Atributo package obsoleto", "Use `namespace = \"$appNamespace\"` no Gradle e remova `package=` do Manifest.")
        }

        // Compute readiness score (0..100)
        val rawScore = 100 - (fails.size * 14) - (warns.size * 5)
        val score = rawScore.coerceIn(0, 100)

        return AndroidValidationReport(
            isAndroidProject = true,
            score = score,
            checks = checks,
            criticalIssues = fails,
            warnings = warns,
        )
    }

    private data class ParsedCatalog(
        val versions: Map<String, String>,
        val libraryAliases: Set<String>,
        val pluginAliases: Set<String>,
        val versionRefsUsed: Set<String>,
    )

    private fun parseVersionCatalog(toml: String): ParsedCatalog {
        val versions = mutableMapOf<String, String>()
        val libAliases = mutableSetOf<String>()
        val pluginAliases = mutableSetOf<String>()
        val versionRefsUsed = mutableSetOf<String>()

        var section = ""
        toml.lineSequence().forEach { rawLine ->
            val line = rawLine.substringBefore('#').trim()
            if (line.isEmpty()) return@forEach
            if (line.startsWith("[") && line.endsWith("]")) {
                section = line.removePrefix("[").removeSuffix("]").trim().lowercase(Locale.ROOT)
                return@forEach
            }
            val eqIdx = line.indexOf('=')
            if (eqIdx <= 0) return@forEach
            val key = line.substring(0, eqIdx).trim()
            val value = line.substring(eqIdx + 1).trim()
            val dotAlias = toGradleAccessor(key)

            Regex("""version\.ref\s*=\s*["']([^"']+)["']""").find(value)?.let {
                versionRefsUsed.add(it.groupValues[1])
            }

            when (section) {
                "versions" -> {
                    val cleanVal = value.trim('"', '\'')
                    versions[key] = cleanVal
                }
                "libraries" -> libAliases.add(dotAlias)
                "plugins" -> pluginAliases.add(dotAlias)
            }
        }
        return ParsedCatalog(versions, libAliases, pluginAliases, versionRefsUsed)
    }

    private fun toGradleAccessor(tomlKey: String): String =
        tomlKey.replace('-', '.').replace('_', '.')
}
