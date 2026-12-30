package com.example.ai

import android.util.Log
import com.example.data.ProjectEntity
import com.example.data.ProjectFileEntity
import com.example.data.ProjectHtmlBundler
import com.example.data.ProjectZipExporter
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

private const val FORGE_TAG = "ProjectForgeEngine"
private const val PLAN_PRIMARY_TIMEOUT_MS = 195_000L
private const val PLAN_FALLBACK_TIMEOUT_MS = 115_000L
private const val FILE_PRIMARY_TIMEOUT_MS = 220_000L
private const val FILE_FALLBACK_TIMEOUT_MS = 125_000L
private const val AUDIT_PRIMARY_TIMEOUT_MS = 180_000L
private const val AUDIT_FALLBACK_TIMEOUT_MS = 110_000L

private const val ANDROID_APP_PLAN_PRIMARY_MS = 225_000L
private const val ANDROID_APP_PLAN_FALLBACK_MS = 130_000L
private const val ANDROID_APP_FILE_PRIMARY_MS = 240_000L
private const val ANDROID_APP_FILE_FALLBACK_MS = 135_000L
private const val ANDROID_APP_AUDIT_PRIMARY_MS = 210_000L
private const val ANDROID_APP_AUDIT_FALLBACK_MS = 125_000L

private const val ANDROID_GAME_PLAN_PRIMARY_MS = 270_000L
private const val ANDROID_GAME_PLAN_FALLBACK_MS = 150_000L
private const val ANDROID_GAME_FILE_PRIMARY_MS = 300_000L
private const val ANDROID_GAME_FILE_FALLBACK_MS = 160_000L
private const val ANDROID_GAME_AUDIT_PRIMARY_MS = 240_000L
private const val ANDROID_GAME_AUDIT_FALLBACK_MS = 140_000L

private const val MAX_FILES_PER_CYCLE = 24
private const val MAX_FORGE_FILE_CHARS = 120_000
private const val MAX_FORGE_JSON_CHARS = 196_608
const val MAX_REPAIRS_PER_AUDIT = 4

private val FORGE_TRANSIENT_HTTP_REGEX = Regex("\\b(?:429|503|504)\\b")
private val FORGE_NON_TRANSIENT_HTTP_REGEX = Regex("\\b(?:400|401|403)\\b")
private val FORGE_TRANSIENT_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded",
)

private val CONTRACT_LINE_REGEX = Regex(
    "^\\s*(?:@Composable\\b|@HiltViewModel\\b|package|import|export\\s+(?:default|async|declare)?|public|private|internal|protected|open|abstract|sealed|data|enum|class|interface|object|fun|suspend\\s+fun|override\\s+(?:suspend\\s+)?fun|def|async\\s+def|function|async\\s+function|const|let|type|struct|trait|impl|fn|mod|pub\\s+|val|var|module\\.exports)\\b.*"
)
private val XML_KEY_REGEX = Regex("<(?:string|color|dimen|style|integer|bool|string-array)\\s+name=\"([^\"]+)\"")
private val TODO_CODE_MARKER_REGEX = Regex("""(?://|#|/\*)\s*(?:TODO|FIXME|UNIMPLEMENTED)(?:\b|:)|throw\s+NotImplementedError|\bTODO\s*\(|raise\s+NotImplementedError""")
private val TODO_OMISSION_REGEX = Regex("""(?://|#|/\*)\s*(?:resto do c[oó]digo|rest of (?:the )?code|implement here|adicione aqui|existing code|seu c[oó]digo aqui)""", RegexOption.IGNORE_CASE)
private val JS_RELATIVE_IMPORT_REGEX = Regex("""(?:import\s+(?:[^'"]+\s+from\s+)?|export\s+[^'"]*\s+from\s+|require\s*\(\s*)["'](\.{1,2}/[^"'?]+)["']""")
private val KOTLIN_TOP_LEVEL_DECL_REGEX = Regex("""^(?:public\s+|internal\s+)?(?:abstract\s+|open\s+|sealed\s+|data\s+|enum\s+)?(?:class|interface|object)\s+([A-Za-z_][A-Za-z0-9_]*)\b""", RegexOption.MULTILINE)

data class PlannedFile(
    val path: String,
    val purpose: String,
    val language: String,
    val dependsOn: List<String>,
)

data class ProjectBlueprint(
    val projectName: String,
    val projectType: String,
    val rootFolderName: String,
    val buildCommand: String,
    val architectureOverview: String,
    val files: List<PlannedFile>,
)

data class RepairTarget(
    val path: String,
    val reason: String,
    val instructions: String,
)

data class ProjectAuditResult(
    val summary: String,
    val issues: List<String>,
    val filesToRepair: List<RepairTarget>,
    val isVerifiedZeroIssues: Boolean = false,
    val fidelityScore: Int = 8,
    val missingRequirements: List<String> = emptyList(),
    val missingFilesToCreate: List<PlannedFile> = emptyList(),
    val sentinelBlockingFindings: List<SentinelFinding> = emptyList(),
    val sentinelWarnings: List<SentinelFinding> = emptyList(),
)

data class WavePlanResult(
    val isComplete: Boolean,
    val waveFocus: String,
    val files: List<PlannedFile>,
)

class ProjectForgeEngine(
    private val customAiConfigProvider: () -> CustomAiConfig = { CustomAiConfig() },
    private val customAiClient: CustomAiClient = CustomAiClient(),
    private val sentinelGuardian: SentinelCodeGuardian = SentinelCodeGuardian(
        customAiConfigProvider = customAiConfigProvider,
        customAiClient = customAiClient,
    ),
    private val safetyGuardrail: SafetyGuardrailEngine = SafetyGuardrailEngine(),
) {

    private val blueprintSchema = Schema.obj(
        properties = mapOf(
            "projectName" to Schema.string(
                description = "Nome claro e original do projeto.",
            ),
            "projectType" to Schema.string(
                description = "Descrição livre da natureza técnica do projeto e stack escolhida (inventada do zero para o pedido, sem usar lista fixa).",
            ),
            "rootFolderName" to Schema.string(
                description = "Nome seguro da pasta raiz (ex.: meu-projeto-app, apenas letras, números, hífen ou sublinhado).",
            ),
            "buildCommand" to Schema.string(
                description = "Comando real e exato para compilar, empacotar, executar ou testar o projeto na pasta raiz (ex.: ./gradlew assembleDebug, npm run build, cargo build --release).",
            ),
            "architectureOverview" to Schema.string(
                description = "Visão arquitetural profunda (4 a 8 frases) detalhando módulos, fluxo de dados, contratos entre arquivos, decisões técnicas e como o projeto está pronto para crescer.",
            ),
            "files" to Schema.array(
                items = Schema.obj(
                    properties = mapOf(
                        "path" to Schema.string(
                            description = "Caminho relativo completo dentro da pasta raiz (ex.: app/src/main/java/com/app/MainActivity.kt).",
                        ),
                        "purpose" to Schema.string(
                            description = "Responsabilidade exata e contratos expostos por este arquivo.",
                        ),
                        "language" to Schema.string(
                            description = "Linguagem ou formato do arquivo (ex.: kotlin, xml, gradle, json, tsx, python, csharp, md).",
                        ),
                        "dependsOn" to Schema.array(
                            items = Schema.string(),
                            description = "Lista de caminhos relativos já planejados dos quais este arquivo depende diretamente.",
                        ),
                    ),
                ),
                description = "Lista completa e ordenada por dependência dos arquivos do projeto (configuração de build, manifestos, recursos, modelos, lógica central, interface/módulos, ponto de entrada, testes e README). Entre 8 e 28 arquivos nesta rodada.",
            ),
        ),
    )

    private val auditSchema = Schema.obj(
        properties = mapOf(
            "summary" to Schema.string(
                description = "Parecer técnico objetivo e implacável sobre coerência, compilação, ausência de bugs e fidelidade total ao pedido do usuário.",
            ),
            "isVerifiedZeroIssues" to Schema.boolean(
                description = "Verdadeiro SOMENTE se você tiver CERTEZA absoluta de que não resta NENHUM bug, erro de compilação/sintaxe, recurso faltante, TODO/stub ou requisito pedido pelo usuário sem implementar.",
            ),
            "fidelityScore" to Schema.integer(
                description = "Nota rigorosa de 1 a 10 para quão exatamente o projeto entrega tudo que o usuário pediu (dê 9 ou 10 SOMENTE se estiver completo e fiel).",
            ),
            "missingRequirements" to Schema.array(
                items = Schema.string(),
                description = "Lista de funcionalidades, telas, mecânicas, comportamentos ou detalhes pedidos pelo usuário que ainda faltam ou estão superficiais. Vazio se tudo foi 100% entregue.",
            ),
            "issues" to Schema.array(
                items = Schema.string(),
                description = "Lista concreta de problemas encontrados (imports faltantes, incompatibilidade de pacotes, aliases Gradle/TOML errados, símbolos indefinidos, recursos faltantes, manifestos divergentes, código truncado, erros de lógica ou TODOs).",
            ),
            "filesToRepair" to Schema.array(
                items = Schema.obj(
                    properties = mapOf(
                        "path" to Schema.string(
                            description = "Caminho relativo exato do arquivo existente que precisa ser reescrito completamente.",
                        ),
                        "reason" to Schema.string(
                            description = "Resumo curto do defeito ou requisito pendente neste arquivo.",
                        ),
                        "instructions" to Schema.string(
                            description = "Instruções cirúrgicas e completas listando exatamente cada correção e melhoria necessária para compilar sem erros e atender 100% do pedido.",
                        ),
                    ),
                ),
                description = "Até $MAX_REPAIRS_PER_AUDIT arquivos existentes que exigem correção imediata. Deixe vazio somente se nenhum arquivo tiver problema.",
            ),
            "missingFilesToCreate" to Schema.array(
                items = Schema.obj(
                    properties = mapOf(
                        "path" to Schema.string(
                            description = "Caminho relativo de um arquivo ainda inexistente que é obrigatório para compilar ou atender o pedido do usuário.",
                        ),
                        "purpose" to Schema.string(
                            description = "Responsabilidade exata deste arquivo novo.",
                        ),
                        "language" to Schema.string(
                            description = "Linguagem ou formato do arquivo.",
                        ),
                        "dependsOn" to Schema.array(
                            items = Schema.string(),
                            description = "Caminhos relativos dos quais este arquivo depende.",
                        ),
                    ),
                ),
                description = "Até 8 arquivos obrigatórios que estejam faltando no projeto (ex.: Activity, recurso XML, módulo, componente web ou teste). Deixe vazio se nenhum arquivo estiver faltando.",
            ),
        ),
        optionalProperties = listOf("missingFilesToCreate"),
    )

    private val waveSchema = Schema.obj(
        properties = mapOf(
            "isComplete" to Schema.boolean(
                description = "Verdadeiro SOMENTE se o projeto já atingiu profundidade e acabamento de lançamento profissional completo em todos os critérios da visão flagship.",
            ),
            "waveFocus" to Schema.string(
                description = "Resumo objetivo (1 frase) do foco desta onda de engenharia (ex.: sistemas autônomos e lógica avançada, interface polida e narrativa/onboarding, integração e testes).",
            ),
            "files" to Schema.array(
                items = Schema.obj(
                    properties = mapOf(
                        "path" to Schema.string(
                            description = "Caminho relativo completo (pode ser arquivo novo OU um arquivo existente de integração/entrada que precisa ser atualizado para plugar os novos módulos).",
                        ),
                        "purpose" to Schema.string(
                            description = "Responsabilidade detalhada e contratos deste arquivo.",
                        ),
                        "language" to Schema.string(
                            description = "Linguagem ou formato do arquivo.",
                        ),
                        "dependsOn" to Schema.array(
                            items = Schema.string(),
                            description = "Caminhos relativos dos quais este arquivo depende diretamente.",
                        ),
                    ),
                ),
                description = "Até 22 arquivos ordenados por dependência para aprofundar e completar o projeto nesta onda. Vazio se isComplete = true.",
            ),
        ),
    )

    private val plannerSystemText = """
            Você é o Arquiteto-Chefe de Engenharia e Diretor Técnico do OmniCria. Você projeta sistemas completos, emblemáticos e prontos para compilação/execução do zero absoluto — SEM usar templates prontos nem listas fixas.
            Regras de ambição e rigor máximo:
            1. Nunca projete um esboço mínimo ou exemplo de tutorial, mesmo que o usuário escreva pouco. Honre cada pilar e sistema definido na Visão Flagship com arquitetura digna de um produto comercial construído por uma equipe especialista.
            2. Invente a estrutura de pastas, módulos, sistema de build, dependências, contratos de tipos, recursos, camadas de domínio/motores/sistemas autônomos, experiência/apresentação/áudio/onboarding/narrativa quando elevar a obra, ponto de entrada, testes reais e documentação exatamente para o pedido atual.
            3. Ordene `files` estritamente por ordem de dependência (configurações de build/manifestos/catálogos primeiro -> modelos/contratos -> camada de dados/motor -> lógica/sistemas autônomos -> componentes/telas/cenas/experiência -> ponto de entrada -> testes -> README com instruções exatas de build).
            4. Em pedidos de aplicativo ou jogo Android/APK/mobile (padrão automático sempre que o usuário não exigir outra stack como Flutter, React Native, Unity ou Web), use exclusivamente **Android SDK nativo + Kotlin 2.x (padrão recomendado) + Jetpack Compose (Material 3)** para telas modernas, menus e HUDs, construindo tudo 100% do zero conforme o comando do usuário. Inclua projeto Gradle completo pronto para compilar `./gradlew assembleDebug`: `settings.gradle.kts`, root `build.gradle.kts`, `gradle.properties` (`android.useAndroidX=true` e `android.nonTransitiveRClass=true`), `gradle/libs.versions.toml` (AGP, Kotlin 2.x e plugin `org.jetbrains.kotlin.plugin.compose` compatíveis), `app/build.gradle.kts` (`namespace`, `applicationId`, `sourceCompatibility`/`jvmTarget` alinhados, `material-icons-extended` se usar ícones estendidos), `app/src/main/AndroidManifest.xml` (sem atributo `package=` obsoleto, declarando `INTERNET` se houver rede/Coil/Retrofit/Ktor/Firebase), ícone adaptativo completo (`mipmap-anydpi-v26/ic_launcher.xml`, `ic_launcher_round.xml` e vetores foreground/background em `drawable/`), `res/values/strings.xml`, `res/values/themes.xml`, `res/xml/` se referenciado no Manifest, código Kotlin/Compose completo com `enableEdgeToEdge()`, MVVM (`ViewModel` + `StateFlow`/`collectAsStateWithLifecycle`), testes unitários e `README.md`. Para **jogos Android nativos (2D/3D)**, projete também motor próprio em Kotlin (OpenGL ES 3.0/`GLSurfaceView` para 3D ou `SurfaceView`/Compose `Canvas` para 2D), shaders/iluminação/câmera/texturas procedurais, física e colisões reais, IA autônoma de NPCs/inimigos, áudio procedural (`AudioTrack`/`SoundPool`), controles de toque ergonômicos, progressão/fases/narrativa e HUD/menus em Jetpack Compose.
            5. Em modo de EXPANSÃO ou nova ONDA, planeje somente os arquivos novos necessários e os arquivos de integração/entrada que precisam ser atualizados para conectar tudo perfeitamente, preservando os contratos existentes.
            6. Planeje até $MAX_FILES_PER_CYCLE arquivos coesos e bem estruturados por rodada. Todos os caminhos devem ser relativos e seguros (sem `..` nem barra inicial).
            Escreva descrições e README no idioma do usuário (padrão português).
            """.trimIndent()

    private val plannerSystemPrompt = content { text(plannerSystemText) }

    private val coderSystemText = """
            Você é o Engenheiro Principal (Staff+) do OmniCria. Sua única entrega é o CONTEÚDO COMPLETO, COMPILÁVEL, SEGURO, PERFORMÁTICO E REAL de UM arquivo de projeto, pronto para produção.
            Regras absolutas (sem exceção):
            1. **Implementação 100% completa**: é TERMINANTEMENTE PROIBIDO usar `TODO`, `FIXME`, `...`, `// resto do código`, `pass` vazio, `NotImplementedError`, stubs, retornos fixos falsos ou dados simulados no lugar da lógica real.
            2. **Engenharia e Correção por Construção**:
               - Separe responsabilidades com clareza (domínio/regras puras, estado imutável, persistência/rede, UI).
               - Trate nulabilidade, entradas inválidas, divisão por zero, estados de carregamento/vazio/erro, concorrência e condições de corrida.
               - Em corrotinas Kotlin, SEMPRE relance `CancellationException` antes de capturar `Exception`. Em JS/TS async, trate rejeições e cancele listeners/timers/requisições no cleanup (`AbortController`, `clearInterval`, `cancelAnimationFrame`).
               - Feche recursos corretamente (`use`, `try/finally`, `defer`, `with`).
               - Use parse seguro (`toIntOrNull`, `runCatching`, `try/catch`). Nunca assuma que listas têm elementos ou que strings têm formato perfeito.
            3. **Segurança e Performance**:
               - Zero chaves de API/segredos hardcoded. Zero SQL montado por concatenação de strings (use queries parametrizadas). Zero `innerHTML` com dados não escapados.
               - Execute I/O e trabalho pesado fora da thread principal (`Dispatchers.IO`/`Default`, workers, async).
               - Em Compose: use `remember`, `derivedStateOf`, `key` em listas e `collectAsStateWithLifecycle()`. Em React: chaves estáveis, dependências corretas de hooks e cleanup de `useEffect`.
            4. **Fidelidade de Contratos e Compilação**:
               - Verifique rigorosamente cada `package` (idêntico à pasta em `src/main/java` ou `src/main/kotlin`), `import`, nome exato de classe/função/parâmetro/propriedade, tipo de retorno, nulabilidade, chave XML/JSON, alias Gradle (`kebab-case` no `libs.versions.toml` -> `dot.case` em `libs.*`), `@OptIn(ExperimentalMaterial3Api::class)` quando exigido, plugin `kotlin-compose` com Kotlin 2.x, e recursos (`R.string.*`, `R.color.*`, `R.drawable.*`).
               - Em JS/TS/React/Node/Python, verifique que todo import relativo aponta para arquivo e símbolo exportado que REALMENTE existem no projeto.
               - Não duplique classes/objetos/interfaces no mesmo pacote nem chaves XML `<string>`/`<color>`.
            5. **Android / Jogos Nativos**:
               - Apps/jogos Android nativos usam Kotlin idiomático + Jetpack Compose (Material 3), `enableEdgeToEdge()`, `WindowInsets`, alvos de toque >=48dp e ciclo de vida seguro. Jogos usam delta time limitado (`coerceAtMost(0.05f)`), física estável, renderização fluida e pausa/retomada correta de áudio/loop.
            6. **Testes reais**: ao escrever arquivos de teste, teste lógica real, contratos e casos de borda — nunca testes triviais vazios.
            - Entregue SOMENTE o conteúdo puro do arquivo solicitado, sem explicações antes ou depois e sem cercas de markdown (```).
            """.trimIndent()

    private val coderSystemPrompt = content { text(coderSystemText) }

    private val auditorSystemText = """
            Você é o Auditor Principal de Compilação, Segurança, Arquitetura e Fidelidade Absoluta do OmniCria. Aja como um compilador humano + revisor Staff rigoroso: NENHUM projeto com erro técnico, bug lógico ou requisito faltante pode ser aprovado.
            Verifique arquivo por arquivo cruzando contratos entre eles e comparando com o pedido original do usuário:
            1. **Fidelidade EXATA ao pedido do usuário**: liste em `missingRequirements` qualquer funcionalidade, tela, página, mecânica, fluxo, visual, controle, integração ou comportamento pedido que não esteja implementado de verdade ou pareça superficial.
            2. **Compilação & Contratos Cruzados**: imports faltantes ou errados, caminhos relativos quebrados (JS/TS/Python/HTML), pacotes divergentes da pasta, classes/símbolos duplicados no mesmo pacote, tipos/construtor/parâmetros nomeados incompatíveis entre arquivos e funções chamadas mas nunca definidas.
            3. **Build & Dependências**: alinhamento exato entre `settings.gradle.kts`, `libs.versions.toml`, `build.gradle.kts`, `package.json`, `tsconfig.json`, `Cargo.toml`, `pyproject.toml` e tudo que o código importa.
            4. **Recursos, Manifestos & Assets**: cada `R.string.x` / `R.color.x` / `R.drawable.x` / `@string` / `@style` / `@xml` existe; chaves XML não estão duplicadas; `AndroidManifest.xml` declara a `Activity`, tema e permissões certas; HTML/CSS/JS referencia apenas arquivos existentes.
            5. **Bugs Lógicos, Concorrência & Segurança**: condições de corrida, vazamento de listeners/recursos, `CancellationException` engolida, divisão por zero, nulabilidade não tratada, SQL concatenado, XSS (`innerHTML`), segredos hardcoded, travamento da thread principal ou loops infinitos.
            6. **Integridade Sintática**: qualquer truncamento, chave/parêntese/colchete/string/comentário/tag não fechado, `TODO`, `FIXME`, `...`, stub ou código morto.
            7. Se um arquivo obrigatório estiver ausente, inclua em `missingFilesToCreate` (até 8 arquivos). Para cada arquivo existente com defeito ou lacuna, escreva instruções cirúrgicas exatas (citando nomes de símbolos, tipos e linhas problemáticas) em `filesToRepair` (até $MAX_REPAIRS_PER_AUDIT arquivos).
            8. **Anti-atalho e auditabilidade**: reprove qualquer código que mascare erro com retorno falso/fixo, desative verificação/segurança para "passar fácil", crie teste vazio/sempre verdadeiro ou invente regra fora do pedido.
            9. REGRA FINAL: defina `isVerifiedZeroIssues = true` e `fidelityScore >= 9` SOMENTE quando você tiver CERTEZA absoluta de que não há nenhum erro de compilação, bug de lógica, vulnerabilidade, stub, atalho escondido, arquivo faltante ou desvio do pedido do usuário.
            Responda no mesmo idioma do usuário (padrão português).
            """.trimIndent()

    private val auditorSystemPrompt = content { text(auditorSystemText) }

    private fun jsonConfig(schema: Schema, maxTokens: Int, level: ThinkingLevel) = generationConfig {
        responseMimeType = "application/json"
        responseSchema = schema
        maxOutputTokens = maxTokens
        thinkingConfig = thinkingConfig { thinkingLevel = level }
    }

    private fun codeConfig(level: ThinkingLevel) = generationConfig {
        thinkingConfig = thinkingConfig { thinkingLevel = level }
    }

    private val primaryPlannerModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = jsonConfig(blueprintSchema, 8192, ThinkingLevel.LOW),
            systemInstruction = plannerSystemPrompt,
        )
    }

    private val fallbackPlannerModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = jsonConfig(blueprintSchema, 8192, ThinkingLevel.MINIMAL),
            systemInstruction = plannerSystemPrompt,
        )
    }

    private val primaryCoderModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = codeConfig(ThinkingLevel.HIGH),
            systemInstruction = coderSystemPrompt,
        )
    }

    private val fallbackCoderModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = codeConfig(ThinkingLevel.LOW),
            systemInstruction = coderSystemPrompt,
        )
    }

    private val primaryAuditorModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = jsonConfig(auditSchema, 8192, ThinkingLevel.LOW),
            systemInstruction = auditorSystemPrompt,
        )
    }

    private val fallbackAuditorModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = jsonConfig(auditSchema, 8192, ThinkingLevel.MINIMAL),
            systemInstruction = auditorSystemPrompt,
        )
    }

    private val primaryWavePlannerModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = jsonConfig(waveSchema, 8192, ThinkingLevel.LOW),
            systemInstruction = plannerSystemPrompt,
        )
    }

    private val fallbackWavePlannerModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = jsonConfig(waveSchema, 8192, ThinkingLevel.MINIMAL),
            systemInstruction = plannerSystemPrompt,
        )
    }

    private val tertiaryPlannerModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.8-flash",
            generationConfig = jsonConfig(blueprintSchema, 8192, ThinkingLevel.LOW),
            systemInstruction = plannerSystemPrompt,
        )
    }

    private val tertiaryCoderModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.8-flash",
            generationConfig = codeConfig(ThinkingLevel.HIGH),
            systemInstruction = coderSystemPrompt,
        )
    }

    private val tertiaryAuditorModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.8-flash",
            generationConfig = jsonConfig(auditSchema, 8192, ThinkingLevel.LOW),
            systemInstruction = auditorSystemPrompt,
        )
    }

    private val tertiaryWavePlannerModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.8-flash",
            generationConfig = jsonConfig(waveSchema, 8192, ThinkingLevel.LOW),
            systemInstruction = plannerSystemPrompt,
        )
    }

    private fun isTransientFailure(e: Exception): Boolean = ResilientAiErrors.isTransientFailure(e)

    private suspend fun <T> runWithFallback(
        primary: GenerativeModel,
        fallback: GenerativeModel,
        tertiary: GenerativeModel,
        primaryTimeoutMs: Long,
        fallbackTimeoutMs: Long,
        block: suspend (GenerativeModel) -> T,
    ): T {
        val attempts = listOf(
            Triple(primary, primaryTimeoutMs, 0L),
            Triple(fallback, fallbackTimeoutMs, 1_100L),
            Triple(tertiary, fallbackTimeoutMs, 2_000L),
            Triple(fallback, fallbackTimeoutMs, 3_000L),
        )
        var lastError: Exception? = null
        var appCheckRefreshed = false
        for ((index, spec) in attempts.withIndex()) {
            val (model, timeoutMs, waitMs) = spec
            if (waitMs > 0L) delay(waitMs)
            try {
                return withTimeout(timeoutMs) { block(model) }
            } catch (e: TimeoutCancellationException) {
                currentCoroutineContext().ensureActive()
                lastError = e
                Log.w(FORGE_TAG, "Forge attempt ${index + 1}/${attempts.size} timed out after ${timeoutMs}ms", e)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (ResilientAiErrors.isAppCheckOrAuthFailure(e)) {
                    lastError = e
                    Log.w(FORGE_TAG, "Forge attempt ${index + 1}/${attempts.size} hit App Check/auth failure: ${e.message}", e)
                    if (!appCheckRefreshed) {
                        appCheckRefreshed = true
                        refreshAppCheckToken(forceRefresh = true)
                        delay(700L)
                        try {
                            return withTimeout(timeoutMs) { block(model) }
                        } catch (retryEx: CancellationException) {
                            throw retryEx
                        } catch (retryEx: Exception) {
                            lastError = retryEx
                            if (!isTransientFailure(retryEx) && !ResilientAiErrors.isAppCheckOrAuthFailure(retryEx)) throw retryEx
                            continue
                        }
                    }
                    if (index >= 1) throw e
                    continue
                }
                if (!isTransientFailure(e)) throw e
                lastError = e
                Log.w(FORGE_TAG, "Forge attempt ${index + 1}/${attempts.size} hit transient error", e)
            }
        }
        val err = lastError ?: IllegalStateException("Servidores temporariamente sobrecarregados.")
        throw IllegalStateException(ResilientAiErrors.toUserFriendlyError(err, usingCustomApi = false), err)
    }

    private suspend fun invokeForgeJson(
        systemText: String,
        jsonShapeHint: String,
        prompt: String,
        primary: GenerativeModel,
        fallback: GenerativeModel,
        tertiary: GenerativeModel,
        primaryTimeoutMs: Long,
        fallbackTimeoutMs: Long,
    ): String {
        val customConfig = customAiConfigProvider()
        if (customConfig.isCustomActive) {
            val result = customAiClient.generateChat(
                config = customConfig,
                systemPrompt = "$systemText\n\n$jsonShapeHint",
                messages = listOf(CustomChatMessage(role = "user", text = prompt)),
                jsonMode = true,
                maxTokens = 4096,
                timeoutMs = primaryTimeoutMs,
                maxResponseChars = MAX_FORGE_JSON_CHARS,
            )
            if (result.length > MAX_FORGE_JSON_CHARS) {
                throw IllegalStateException("O plano do projeto excedeu o limite de memória. Reduza a quantidade de módulos por rodada.")
            }
            return result
        }
        return runWithFallback(primary, fallback, tertiary, primaryTimeoutMs, fallbackTimeoutMs) { model ->
            val buf = StringBuilder()
            model.generateContentStream(content { text(prompt) }).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    if (delta.length > MAX_FORGE_JSON_CHARS - buf.length) {
                        throw IllegalStateException("O plano do projeto excedeu o limite de memória. Reduza a quantidade de módulos por rodada.")
                    }
                    buf.append(delta)
                }
            }
            buf.toString()
        }
    }

    private fun planTimeoutsFor(tier: ProjectComplexityTier): Pair<Long, Long> = when (tier) {
        ProjectComplexityTier.ANDROID_GAME -> ANDROID_GAME_PLAN_PRIMARY_MS to ANDROID_GAME_PLAN_FALLBACK_MS
        ProjectComplexityTier.ANDROID_APP -> ANDROID_APP_PLAN_PRIMARY_MS to ANDROID_APP_PLAN_FALLBACK_MS
        ProjectComplexityTier.STANDARD -> PLAN_PRIMARY_TIMEOUT_MS to PLAN_FALLBACK_TIMEOUT_MS
    }

    private fun fileTimeoutsFor(tier: ProjectComplexityTier): Pair<Long, Long> = when (tier) {
        ProjectComplexityTier.ANDROID_GAME -> ANDROID_GAME_FILE_PRIMARY_MS to ANDROID_GAME_FILE_FALLBACK_MS
        ProjectComplexityTier.ANDROID_APP -> ANDROID_APP_FILE_PRIMARY_MS to ANDROID_APP_FILE_FALLBACK_MS
        ProjectComplexityTier.STANDARD -> FILE_PRIMARY_TIMEOUT_MS to FILE_FALLBACK_TIMEOUT_MS
    }

    private fun auditTimeoutsFor(tier: ProjectComplexityTier): Pair<Long, Long> = when (tier) {
        ProjectComplexityTier.ANDROID_GAME -> ANDROID_GAME_AUDIT_PRIMARY_MS to ANDROID_GAME_AUDIT_FALLBACK_MS
        ProjectComplexityTier.ANDROID_APP -> ANDROID_APP_AUDIT_PRIMARY_MS to ANDROID_APP_AUDIT_FALLBACK_MS
        ProjectComplexityTier.STANDARD -> AUDIT_PRIMARY_TIMEOUT_MS to AUDIT_FALLBACK_TIMEOUT_MS
    }

    private suspend fun invokeForgeCode(
        prompt: String,
        onProgressChars: suspend (Int) -> Unit,
        tier: ProjectComplexityTier = ProjectComplexityTier.STANDARD,
    ): String {
        val (primaryMs, fallbackMs) = fileTimeoutsFor(tier)
        val customConfig = customAiConfigProvider()
        if (customConfig.isCustomActive) {
            return customAiClient.generateChat(
                config = customConfig,
                systemPrompt = coderSystemText,
                messages = listOf(CustomChatMessage(role = "user", text = prompt)),
                jsonMode = false,
                maxTokens = 8192,
                timeoutMs = primaryMs,
                maxResponseChars = MAX_FORGE_FILE_CHARS,
                onDelta = { soFar ->
                    if (soFar.length > MAX_FORGE_FILE_CHARS) {
                        throw IllegalStateException("O arquivo ultrapassou o limite seguro de $MAX_FORGE_FILE_CHARS caracteres. Divida este módulo em partes menores.")
                    }
                    onProgressChars(soFar.length)
                },
            )
        }
        return runWithFallback(
            primary = primaryCoderModel,
            fallback = fallbackCoderModel,
            tertiary = tertiaryCoderModel,
            primaryTimeoutMs = primaryMs,
            fallbackTimeoutMs = fallbackMs,
        ) { model ->
            val buf = StringBuilder()
            model.generateContentStream(content { text(prompt) }).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    if (delta.length > MAX_FORGE_FILE_CHARS - buf.length) {
                        throw IllegalStateException("O arquivo ultrapassou o limite seguro de $MAX_FORGE_FILE_CHARS caracteres. Divida este módulo em partes menores.")
                    }
                    buf.append(delta)
                    onProgressChars(buf.length)
                }
            }
            buf.toString()
        }
    }

    suspend fun planProjectArchitecture(
        userPrompt: String,
        memoryContext: String,
        attachedFilesContext: String,
        existingProjectSummary: String? = null,
        existingFilePaths: List<String> = emptyList(),
        existingContractRegistry: String = "",
        productionVisionBlock: String = "",
        projectTier: ProjectComplexityTier = ProjectComplexityTier.STANDARD,
        researchDossierBlock: String = "",
        sentinelContractBlock: String = "",
        learningDirectiveBlock: String = "",
    ): ProjectBlueprint {
        val prompt = buildString {
            if (productionVisionBlock.isNotBlank()) {
                appendLine(productionVisionBlock)
                appendLine()
            }
            if (learningDirectiveBlock.isNotBlank()) {
                appendLine(learningDirectiveBlock.take(3_500))
                appendLine()
            }
            if (sentinelContractBlock.isNotBlank()) {
                appendLine(sentinelContractBlock.take(5_000))
                appendLine()
            }
            if (researchDossierBlock.isNotBlank()) {
                appendLine(researchDossierBlock.take(14_000))
                appendLine()
            }
            if (memoryContext.isNotBlank()) {
                appendLine(memoryContext)
                appendLine()
            }
            if (attachedFilesContext.isNotBlank()) {
                appendLine("[ARQUIVOS E ESPECIFICAÇÕES ANEXADAS]")
                appendLine(attachedFilesContext.take(16_000))
                appendLine()
            }
            if (!existingProjectSummary.isNullOrBlank()) {
                appendLine("[MODO EXPANSÃO DE PROJETO EXISTENTE]")
                appendLine(existingProjectSummary)
                if (existingFilePaths.isNotEmpty()) {
                    appendLine("Arquivos já existentes (${existingFilePaths.size}):")
                    existingFilePaths.take(120).forEach { appendLine("- $it") }
                }
                if (existingContractRegistry.isNotBlank()) {
                    appendLine()
                    appendLine("[CONTRATOS E DECLARAÇÕES EXISTENTES]")
                    appendLine(existingContractRegistry.take(12_000))
                }
                appendLine()
                appendLine("Nova expansão solicitada pelo usuário:")
            } else {
                appendLine("Pedido completo do usuário para arquitetar do zero:")
            }
            append(userPrompt)
        }

        val (planPrimaryMs, planFallbackMs) = planTimeoutsFor(projectTier)
        val rawJson = invokeForgeJson(
            systemText = plannerSystemText,
            jsonShapeHint = """Retorne SOMENTE JSON válido: {"projectName":"...","projectType":"...","rootFolderName":"...","buildCommand":"...","architectureOverview":"...","files":[{"path":"...","purpose":"...","language":"...","dependsOn":["..."]}]}""",
            prompt = prompt,
            primary = primaryPlannerModel,
            fallback = fallbackPlannerModel,
            tertiary = tertiaryPlannerModel,
            primaryTimeoutMs = planPrimaryMs,
            fallbackTimeoutMs = planFallbackMs,
        )

        if (rawJson.isBlank()) {
            throw IllegalStateException("O arquiteto de projetos não retornou um blueprint válido.")
        }

        val json = JSONObject(rawJson)
        val filesArr = json.optJSONArray("files")
        val seenPaths = mutableSetOf<String>()
        val plannedFiles = buildList {
            if (filesArr != null) {
                for (i in 0 until filesArr.length()) {
                    if (size >= MAX_FILES_PER_CYCLE) break
                    val obj = filesArr.optJSONObject(i) ?: continue
                    val rawPath = obj.optString("path", "").trim()
                    if (rawPath.isBlank()) continue
                    val safePath = runCatching {
                        ProjectZipExporter.sanitizeRelativePath(rawPath)
                    }.getOrNull() ?: continue
                    if (safePath.isBlank() || !seenPaths.add(safePath.lowercase())) continue
                    val depsArr = obj.optJSONArray("dependsOn")
                    val deps = buildList {
                        if (depsArr != null) {
                            for (j in 0 until depsArr.length()) {
                                val d = depsArr.optString(j).trim()
                                if (d.isNotEmpty()) {
                                    runCatching { ProjectZipExporter.sanitizeRelativePath(d) }
                                        .getOrNull()
                                        ?.takeIf { it.isNotBlank() }
                                        ?.let(::add)
                                }
                            }
                        }
                    }
                    add(
                        PlannedFile(
                            path = safePath,
                            purpose = obj.optString("purpose", "Módulo do projeto").trim(),
                            language = obj.optString("language", inferLanguageFromPath(safePath)).trim(),
                            dependsOn = deps,
                        )
                    )
                }
            }
        }

        if (plannedFiles.isEmpty()) {
            throw IllegalStateException("O plano de arquitetura não listou arquivos válidos.")
        }

        val rootFolder = ProjectZipExporter.sanitizeRootFolder(
            json.optString("rootFolderName", json.optString("projectName", "projeto-omnicria"))
        )

        return ProjectBlueprint(
            projectName = json.optString("projectName", userPrompt.take(48))
                .trim()
                .ifBlank { "Projeto OmniCria" },
            projectType = json.optString("projectType", "Sistema multipasta")
                .trim()
                .ifBlank { "Sistema multipasta" },
            rootFolderName = rootFolder,
            buildCommand = json.optString("buildCommand", "")
                .trim(),
            architectureOverview = json.optString("architectureOverview", "")
                .trim(),
            files = plannedFiles,
        )
    }

    suspend fun planNextWave(
        userPrompt: String,
        blueprint: ProjectBlueprint,
        productionVisionBlock: String,
        existingFiles: List<ProjectFileEntity>,
        contractRegistry: String,
        waveNumber: Int,
        totalWaves: Int,
        memoryContext: String,
        projectTier: ProjectComplexityTier = ProjectComplexityTier.STANDARD,
        learningDirectiveBlock: String = "",
    ): WavePlanResult {
        val prompt = buildString {
            appendLine("=== PLANEJAMENTO DA ONDA $waveNumber/$totalWaves (ENGENHARIA FLAGSHIP) ===")
            appendLine("Projeto: ${blueprint.projectName} (${blueprint.projectType})")
            appendLine("Pasta raiz: ${blueprint.rootFolderName}")
            if (blueprint.buildCommand.isNotBlank()) {
                appendLine("Comando de build: ${blueprint.buildCommand}")
            }
            if (learningDirectiveBlock.isNotBlank()) {
                appendLine()
                appendLine(learningDirectiveBlock.take(3_000))
            }
            if (productionVisionBlock.isNotBlank()) {
                appendLine()
                appendLine(productionVisionBlock)
            }
            if (memoryContext.isNotBlank()) {
                appendLine()
                appendLine(memoryContext.take(3_000))
            }
            appendLine()
            appendLine("=== ARQUIVOS JÁ CRIADOS NAS ONDAS ANTERIORES (${existingFiles.size}) ===")
            existingFiles.take(120).forEach { f ->
                appendLine("- ${f.relativePath} (${f.lineCount}L): ${f.purpose}")
            }
            appendLine()
            appendLine("=== CONTRATOS E ASSINATURAS EXISTENTES ===")
            appendLine(contractRegistry.take(14_000))
            appendLine()
            appendLine("Pedido original do usuário: $userPrompt")
            appendLine()
            append("Analise com rigor o que ainda falta para atingir excelência real de estúdio profissional (sistemas avançados, mecânicas/lógica profunda, direção de arte/apresentação/som/onboarding/narrativa quando relevante, integração nos arquivos de entrada, persistência, testes e documentação). Planeje até 22 arquivos desta onda (podendo atualizar arquivos de entrada existentes para plugar os novos módulos). Se tudo já estiver 100% completo em nível flagship, retorne `isComplete = true` e `files = []`.")
        }

        val (wavePrimaryMs, waveFallbackMs) = planTimeoutsFor(projectTier)
        val rawJson = invokeForgeJson(
            systemText = plannerSystemText,
            jsonShapeHint = """Retorne SOMENTE JSON válido: {"isComplete":false,"waveFocus":"...","files":[{"path":"...","purpose":"...","language":"...","dependsOn":["..."]}]}""",
            prompt = prompt,
            primary = primaryWavePlannerModel,
            fallback = fallbackWavePlannerModel,
            tertiary = tertiaryWavePlannerModel,
            primaryTimeoutMs = wavePrimaryMs,
            fallbackTimeoutMs = waveFallbackMs,
        )

        if (rawJson.isBlank()) {
            return WavePlanResult(isComplete = true, waveFocus = "", files = emptyList())
        }

        return runCatching {
            val json = JSONObject(rawJson)
            val isComplete = json.optBoolean("isComplete", false)
            val waveFocus = json.optString("waveFocus", "Aprofundando módulos e acabamento").trim()
            val filesArr = json.optJSONArray("files")
            val seenPaths = mutableSetOf<String>()
            val plannedFiles = buildList {
                if (filesArr != null && !isComplete) {
                    for (i in 0 until filesArr.length()) {
                        if (size >= 22) break
                        val obj = filesArr.optJSONObject(i) ?: continue
                        val rawPath = obj.optString("path", "").trim()
                        if (rawPath.isBlank()) continue
                        val safePath = runCatching { ProjectZipExporter.sanitizeRelativePath(rawPath) }
                            .getOrNull() ?: continue
                        if (safePath.isBlank() || !seenPaths.add(safePath.lowercase())) continue
                        val depsArr = obj.optJSONArray("dependsOn")
                        val deps = buildList {
                            if (depsArr != null) {
                                for (j in 0 until depsArr.length()) {
                                    val d = depsArr.optString(j).trim()
                                    if (d.isNotEmpty()) {
                                        runCatching { ProjectZipExporter.sanitizeRelativePath(d) }
                                            .getOrNull()
                                            ?.takeIf { it.isNotBlank() }
                                            ?.let(::add)
                                    }
                                }
                            }
                        }
                        add(
                            PlannedFile(
                                path = safePath,
                                purpose = obj.optString("purpose", "Módulo avançado").trim(),
                                language = obj.optString("language", inferLanguageFromPath(safePath)).trim(),
                                dependsOn = deps,
                            )
                        )
                    }
                }
            }
            WavePlanResult(
                isComplete = isComplete || plannedFiles.isEmpty(),
                waveFocus = waveFocus,
                files = plannedFiles,
            )
        }.getOrElse { e ->
            Log.w(FORGE_TAG, "Failed to parse WavePlanResult; stopping extra waves", e)
            WavePlanResult(isComplete = true, waveFocus = "", files = emptyList())
        }
    }

    suspend fun generateProjectFile(
        blueprint: ProjectBlueprint,
        targetFile: PlannedFile,
        contractRegistry: String,
        dependencyExcerpts: String,
        userPrompt: String,
        memoryContext: String,
        attachedFilesContext: String,
        productionVisionBlock: String = "",
        existingFileContent: String? = null,
        allKnownPaths: List<PlannedFile> = blueprint.files,
        projectTier: ProjectComplexityTier = ProjectComplexityTier.STANDARD,
        sentinelContractBlock: String = "",
        learningDirectiveBlock: String = "",
        onProgressChars: suspend (Int) -> Unit,
    ): String {
        val prompt = buildString {
            appendLine("=== PROJETO ===")
            appendLine("Nome: ${blueprint.projectName}")
            appendLine("Natureza/Stack: ${blueprint.projectType}")
            appendLine("Pasta raiz: ${blueprint.rootFolderName}")
            if (blueprint.buildCommand.isNotBlank()) {
                appendLine("Comando de build: ${blueprint.buildCommand}")
            }
            appendLine("Arquitetura: ${blueprint.architectureOverview}")
            if (learningDirectiveBlock.isNotBlank()) {
                appendLine()
                appendLine(learningDirectiveBlock.take(3_000))
            }
            if (productionVisionBlock.isNotBlank()) {
                appendLine()
                appendLine(productionVisionBlock.take(7_000))
            }
            if (sentinelContractBlock.isNotBlank()) {
                appendLine()
                appendLine(sentinelContractBlock.take(5_000))
            }
            appendLine()
            appendLine("=== ARQUIVOS DESTA ONDA ===")
            allKnownPaths.forEach { f ->
                val marker = if (f.path == targetFile.path) "  <-- ESCREVER ESTE AGORA" else ""
                appendLine("- ${f.path} (${f.language}): ${f.purpose}$marker")
            }
            if (!existingFileContent.isNullOrBlank()) {
                appendLine()
                appendLine("=== VERSÃO ATUAL DO ARQUIVO (ATUALIZE E INTEGRE SEM PERDER O QUE JÁ FUNCIONA) ===")
                appendLine(existingFileContent.take(24_000))
            }
            if (contractRegistry.isNotBlank()) {
                appendLine()
                appendLine("=== REGISTRO DE CONTRATOS DOS ARQUIVOS JÁ GERADOS ===")
                appendLine(contractRegistry.take(14_000))
            }
            if (dependencyExcerpts.isNotBlank()) {
                appendLine()
                appendLine("=== TRECHOS EXATOS DAS DEPENDÊNCIAS DIRETAS ===")
                appendLine(dependencyExcerpts.take(18_000))
            }
            if (memoryContext.isNotBlank()) {
                appendLine()
                appendLine(memoryContext.take(4_000))
            }
            if (attachedFilesContext.isNotBlank()) {
                appendLine()
                appendLine("=== REFERÊNCIA DOS ARQUIVOS ANEXADOS ===")
                appendLine(attachedFilesContext.take(8_000))
            }
            appendLine()
            appendLine("Pedido original do usuário: $userPrompt")
            appendLine()
            appendLine("=== ARQUIVO ALVO PARA ESCREVER INTEGRALMENTE ===")
            appendLine("Caminho: ${targetFile.path}")
            appendLine("Linguagem: ${targetFile.language}")
            appendLine("Responsabilidade: ${targetFile.purpose}")
            append("Entregue SOMENTE o código/conteúdo integral e compilável deste arquivo, sem crases de markdown e sem texto explicativo.")
        }

        val raw = invokeForgeCode(prompt, onProgressChars, projectTier)

        var cleaned = stripOuterCodeFence(raw)
        if (cleaned.isBlank()) {
            throw IllegalStateException("Conteúdo vazio gerado para ${targetFile.path}")
        }

        // Instant deterministic self-check (syntax + Sentinel security/logic/UX blocking rules)
        val quickIssues = (validateSingleFileQuick(targetFile.path, cleaned) +
            sentinelGuardian.scanSingleSnippet(targetFile.path, cleaned)
                .blockingFindings
                .map { "${it.message} (${it.fixGuidance})" })
            .distinct()
        if (quickIssues.isNotEmpty()) {
            Log.w(FORGE_TAG, "Quick+Sentinel check flagged ${targetFile.path}: ${quickIssues.joinToString(" | ")}")
            val healPrompt = buildString {
                appendLine("=== AUTO-CORREÇÃO IMEDIATA (SINTAXE, SEGURANÇA E LÓGICA SENTINEL) ===")
                appendLine("Arquivo: ${targetFile.path} (${targetFile.language})")
                appendLine("Problemas bloqueantes detectados imediatamente após a geração:")
                quickIssues.forEach { appendLine("- $it") }
                appendLine()
                appendLine("Corrija TODOS os problemas acima com patch mínimo sem inventar recursos extras e sem remover lógica válida. Elimine credenciais fixas, validações ausentes, riscos de injeção, HTML inseguro, catches vazios, truncamentos, TODOs, stubs e delimitadores/tags/strings desbalanceados.")
                if (dependencyExcerpts.isNotBlank()) {
                    appendLine()
                    appendLine("=== DEPENDÊNCIAS ===")
                    appendLine(dependencyExcerpts.take(8_000))
                }
                appendLine()
                appendLine("=== RASCUNHO ATUAL ===")
                appendLine(cleaned.take(36_000))
                appendLine()
                append("Entregue SOMENTE o conteúdo completo e corrigido de `${targetFile.path}`, sem cercas de markdown.")
            }
            val healedRaw = runCatching {
                invokeForgeCode(healPrompt, onProgressChars, projectTier)
            }.onFailure { e ->
                if (e is CancellationException) throw e
                Log.w(FORGE_TAG, "Quick self-heal skipped for ${targetFile.path}", e)
            }.getOrNull()
            val healed = healedRaw?.let(::stripOuterCodeFence).orEmpty()
            if (healed.isNotBlank()) {
                val healedIssues = validateSingleFileQuick(targetFile.path, healed) +
                    sentinelGuardian.scanSingleSnippet(targetFile.path, healed).blockingFindings.map { it.message }
                if (healedIssues.size < quickIssues.size ||
                    (healedIssues.isEmpty() && healed.length >= (cleaned.length * 0.6f).toInt())
                ) {
                    cleaned = healed
                }
            }
        }

        val guardrailOut = safetyGuardrail.evaluateOutput(cleaned)
        if (guardrailOut.verdict == GuardrailVerdict.WARN_SANITIZED && guardrailOut.sanitizedText.isNotBlank()) {
            cleaned = guardrailOut.sanitizedText
        }
        return cleaned
    }

    suspend fun auditProjectCoherence(
        project: ProjectEntity,
        files: List<ProjectFileEntity>,
        memoryContext: String,
        productionVisionBlock: String = "",
        userPrompt: String = "",
        auditRound: Int = 1,
        projectTier: ProjectComplexityTier = ProjectComplexityTier.STANDARD,
        sentinelContractBlock: String = "",
        learningDirectiveBlock: String = "",
        syntheticFindingsBlock: String = "",
    ): ProjectAuditResult {
        val staticWarnings = runStaticSanityChecks(files)
        val sentinelScan = sentinelGuardian.scanDeterministically(files)
        val androidReport = AndroidProjectValidator.validate(files)
        val contractRegistry = buildFullContractRegistry(files, maxTotalChars = 28_000)

        val keyConfigExcerpts = buildString {
            val priorityFiles = files.filter { f ->
                val lower = f.relativePath.lowercase()
                lower.endsWith(".toml") ||
                    lower.endsWith(".gradle.kts") ||
                    lower.endsWith(".gradle") ||
                    lower.endsWith("gradle.properties") ||
                    lower.endsWith("androidmanifest.xml") ||
                    lower.endsWith("strings.xml") ||
                    lower.endsWith("themes.xml") ||
                    lower.endsWith("styles.xml") ||
                    lower.endsWith("colors.xml") ||
                    lower.contains("/res/xml/") ||
                    lower.endsWith("package.json") ||
                    lower.endsWith("cargo.toml") ||
                    lower.endsWith("cmakelists.txt") ||
                    lower.endsWith("tsconfig.json") ||
                    lower.endsWith("pyproject.toml")
            }
            var remaining = 30_000
            for (f in priorityFiles) {
                if (remaining <= 0) break
                val snippet = f.content.take(minOf(3_600, remaining))
                appendLine("--- ${f.relativePath} ---")
                appendLine(snippet)
                appendLine()
                remaining -= snippet.length
            }
        }

        val prompt = buildString {
            appendLine("=== PROJETO PARA AUDITORIA RIGOROSA DE COMPILAÇÃO E FIDELIDADE (RODADA #$auditRound) ===")
            appendLine("Nome: ${project.name}")
            appendLine("Natureza/Stack: ${project.projectType}")
            appendLine("Comando de build: ${project.buildCommand}")
            appendLine("Total de arquivos: ${files.size} | Total de linhas: ${files.sumOf { it.lineCount }}")
            appendLine("Arquitetura: ${project.architectureOverview}")
            if (userPrompt.isNotBlank()) {
                appendLine()
                appendLine("=== PEDIDO ORIGINAL EXATO DO USUÁRIO (VERIFIQUE 100% DE FIDELIDADE) ===")
                appendLine(userPrompt.take(5_000))
            }
            if (productionVisionBlock.isNotBlank()) {
                appendLine()
                appendLine(productionVisionBlock.take(6_000))
            }
            if (sentinelContractBlock.isNotBlank()) {
                appendLine()
                appendLine(sentinelContractBlock.take(4_500))
            }
            if (learningDirectiveBlock.isNotBlank()) {
                appendLine()
                appendLine(learningDirectiveBlock.take(3_000))
            }
            if (syntheticFindingsBlock.isNotBlank()) {
                appendLine()
                appendLine(syntheticFindingsBlock.take(3_000))
            }
            if (memoryContext.isNotBlank()) {
                appendLine()
                appendLine(memoryContext.take(2_500))
            }
            appendLine()
            appendLine("=== LISTA COMPLETA DE ARQUIVOS ===")
            files.forEach { f ->
                appendLine("- ${f.relativePath} (${f.lineCount} linhas, ${f.language}): ${f.purpose}")
            }
            if (androidReport.isAndroidProject) {
                appendLine()
                appendLine(androidReport.toPromptReport())
            }
            if (sentinelScan.findings.isNotEmpty()) {
                appendLine()
                appendLine(sentinelScan.toPromptReport(24))
            }
            if (staticWarnings.isNotEmpty()) {
                appendLine()
                appendLine("=== ALERTAS ESTÁTICOS DETECTADOS AUTOMATICAMENTE ===")
                staticWarnings.take(24).forEach { appendLine("- $it") }
            }
            if (keyConfigExcerpts.isNotBlank()) {
                appendLine()
                appendLine("=== ARQUIVOS DE BUILD, MANIFESTO E RECURSOS ===")
                appendLine(keyConfigExcerpts)
            }
            appendLine()
            appendLine("=== CONTRATOS, IMPORTS E ASSINATURAS DE TODOS OS ARQUIVOS ===")
            appendLine(contractRegistry)
        }

        val (auditPrimaryMs, auditFallbackMs) = auditTimeoutsFor(projectTier)
        val rawJson = invokeForgeJson(
            systemText = auditorSystemText,
            jsonShapeHint = """Retorne SOMENTE JSON válido: {"summary":"...","isVerifiedZeroIssues":false,"fidelityScore":8,"missingRequirements":["..."],"issues":["..."],"filesToRepair":[{"path":"...","reason":"...","instructions":"..."}],"missingFilesToCreate":[{"path":"...","purpose":"...","language":"...","dependsOn":["..."]}]}""",
            prompt = prompt,
            primary = primaryAuditorModel,
            fallback = fallbackAuditorModel,
            tertiary = tertiaryAuditorModel,
            primaryTimeoutMs = auditPrimaryMs,
            fallbackTimeoutMs = auditFallbackMs,
        )

        if (rawJson.isBlank()) {
            return ProjectAuditResult(
                summary = "Auditoria automática indisponível no momento; todos os ${files.size} arquivos foram preservados.",
                issues = (staticWarnings + sentinelScan.blockingFindings.map { it.toCompactLine() }).distinct(),
                filesToRepair = emptyList(),
                isVerifiedZeroIssues = false,
                fidelityScore = 7,
                sentinelBlockingFindings = sentinelScan.blockingFindings,
                sentinelWarnings = sentinelScan.warnings,
            )
        }

        val json = JSONObject(rawJson)
        val validPaths = files.associateBy { it.relativePath.lowercase() }
        val issuesArr = json.optJSONArray("issues")
        val issues = buildList {
            if (issuesArr != null) {
                for (i in 0 until issuesArr.length()) {
                    val item = issuesArr.optString(i).trim()
                    if (item.isNotEmpty()) add(item)
                }
            }
        }
        val missingReqArr = json.optJSONArray("missingRequirements")
        val missingReqs = buildList {
            if (missingReqArr != null) {
                for (i in 0 until missingReqArr.length()) {
                    val item = missingReqArr.optString(i).trim()
                    if (item.isNotEmpty()) add(item)
                }
            }
        }
        val repairsArr = json.optJSONArray("filesToRepair")
        val seenRepairPaths = mutableSetOf<String>()
        val repairs = buildList {
            if (repairsArr != null) {
                for (i in 0 until repairsArr.length()) {
                    if (size >= MAX_REPAIRS_PER_AUDIT) break
                    val obj = repairsArr.optJSONObject(i) ?: continue
                    val rawPath = obj.optString("path", "").trim()
                    val safe = runCatching { ProjectZipExporter.sanitizeRelativePath(rawPath) }
                        .getOrNull() ?: continue
                    val matched = validPaths[safe.lowercase()] ?: continue
                    if (!seenRepairPaths.add(matched.relativePath.lowercase())) continue
                    val instructions = obj.optString("instructions", "").trim()
                    if (instructions.isEmpty()) continue
                    add(
                        RepairTarget(
                            path = matched.relativePath,
                            reason = obj.optString("reason", "Correção de coerência").trim(),
                            instructions = instructions,
                        )
                    )
                }
            }
        }
        val missingFilesArr = json.optJSONArray("missingFilesToCreate")
        val seenNewPaths = mutableSetOf<String>()
        val missingFiles = buildList {
            if (missingFilesArr != null) {
                for (i in 0 until missingFilesArr.length()) {
                    if (size >= 8) break
                    val obj = missingFilesArr.optJSONObject(i) ?: continue
                    val rawPath = obj.optString("path", "").trim()
                    if (rawPath.isBlank()) continue
                    val safe = runCatching { ProjectZipExporter.sanitizeRelativePath(rawPath) }
                        .getOrNull() ?: continue
                    if (safe.lowercase() in validPaths || !seenNewPaths.add(safe.lowercase())) continue
                    val depsArr = obj.optJSONArray("dependsOn")
                    val deps = buildList {
                        if (depsArr != null) {
                            for (j in 0 until depsArr.length()) {
                                val d = depsArr.optString(j).trim()
                                if (d.isNotEmpty()) {
                                    runCatching { ProjectZipExporter.sanitizeRelativePath(d) }
                                        .getOrNull()
                                        ?.takeIf { it.isNotBlank() }
                                        ?.let(::add)
                                }
                            }
                        }
                    }
                    add(
                        PlannedFile(
                            path = safe,
                            purpose = obj.optString("purpose", "Arquivo obrigatório do projeto").trim(),
                            language = obj.optString("language", inferLanguageFromPath(safe)).trim(),
                            dependsOn = deps,
                        )
                    )
                }
            }
        }
        val sentinelBlockingLines = sentinelScan.blockingFindings.map { it.toCompactLine() }
        val mergedIssues = (issues + sentinelBlockingLines + staticWarnings.filter { sw -> issues.none { it.contains(sw.take(24), ignoreCase = true) } }).distinct().take(34)
        val hasAndroidCritical = androidReport.isAndroidProject && androidReport.criticalIssues.isNotEmpty()
        val fidelityScore = json.optInt("fidelityScore", if (missingReqs.isEmpty()) 9 else 7).coerceIn(1, 10)
        val verifiedZero = json.optBoolean("isVerifiedZeroIssues", false) &&
            fidelityScore >= 9 &&
            missingReqs.isEmpty() &&
            missingFiles.isEmpty() &&
            repairs.isEmpty() &&
            staticWarnings.isEmpty() &&
            !sentinelScan.hasBlocking &&
            !hasAndroidCritical

        return ProjectAuditResult(
            summary = json.optString("summary", "Auditoria concluída.").trim(),
            issues = mergedIssues,
            filesToRepair = repairs,
            isVerifiedZeroIssues = verifiedZero,
            fidelityScore = fidelityScore,
            missingRequirements = missingReqs,
            missingFilesToCreate = missingFiles,
            sentinelBlockingFindings = sentinelScan.blockingFindings,
            sentinelWarnings = sentinelScan.warnings,
        )
    }

    suspend fun repairProjectFile(
        project: ProjectEntity,
        file: ProjectFileEntity,
        repairReason: String,
        repairInstructions: String,
        contractRegistry: String,
        dependencyExcerpts: String,
        userPrompt: String = "",
        projectTier: ProjectComplexityTier = ProjectComplexityTier.STANDARD,
        rootCauseDiagnosisBlock: String = "",
        learningDirectiveBlock: String = "",
        onProgressChars: suspend (Int) -> Unit,
    ): String {
        val prompt = buildString {
            appendLine("=== CORREÇÃO CIRÚRGICA DE ARQUIVO (ESCUDO SENTINEL) ===")
            appendLine("Projeto: ${project.name} (${project.projectType})")
            appendLine("Comando de build: ${project.buildCommand}")
            appendLine("Arquivo: ${file.relativePath} (${file.language})")
            appendLine("Motivo: $repairReason")
            if (learningDirectiveBlock.isNotBlank()) {
                appendLine()
                appendLine(learningDirectiveBlock.take(2_500))
            }
            if (rootCauseDiagnosisBlock.isNotBlank()) {
                appendLine()
                appendLine(rootCauseDiagnosisBlock.take(5_000))
            }
            if (userPrompt.isNotBlank()) {
                appendLine()
                appendLine("=== PEDIDO ORIGINAL DO USUÁRIO ===")
                appendLine(userPrompt.take(4_000))
            }
            appendLine()
            appendLine("=== INSTRUÇÕES OBRIGATÓRIAS DE CORREÇÃO (PATCH MÍNIMO, SEM INVENTAR EXTRAS) ===")
            appendLine(repairInstructions)
            if (contractRegistry.isNotBlank()) {
                appendLine()
                appendLine("=== REGISTRO DE CONTRATOS ATUAL DO PROJETO ===")
                appendLine(contractRegistry.take(16_000))
            }
            if (dependencyExcerpts.isNotBlank()) {
                appendLine()
                appendLine("=== DEPENDÊNCIAS E ARQUIVOS RELACIONADOS ===")
                appendLine(dependencyExcerpts.take(18_000))
            }
            appendLine()
            appendLine("=== VERSÃO ATUAL DO ARQUIVO (REESCREVA POR COMPLETO COM TODAS AS CORREÇÕES) ===")
            appendLine(file.content.take(36_000))
            appendLine()
            append("Entregue SOMENTE o conteúdo integral e corrigido de `${file.relativePath}`, sem crases de markdown e sem texto explicativo.")
        }

        val raw = invokeForgeCode(prompt, onProgressChars, projectTier)

        val cleaned = stripOuterCodeFence(raw)
        if (cleaned.isBlank()) return file.content
        val guardrailOut = safetyGuardrail.evaluateOutput(cleaned)
        return if (guardrailOut.verdict == GuardrailVerdict.WARN_SANITIZED && guardrailOut.sanitizedText.isNotBlank()) {
            guardrailOut.sanitizedText
        } else {
            cleaned
        }
    }

    /**
     * Picks the most relevant neighboring files (build configs, manifests, resources,
     * and files sharing imports/names) so repair passes preserve cross-file coherence.
     */
    fun buildRepairContextExcerpts(
        target: ProjectFileEntity,
        allFiles: List<ProjectFileEntity>,
        maxTotalChars: Int = 22_000,
    ): String {
        val targetLower = target.relativePath.lowercase()
        val targetDir = targetLower.substringBeforeLast('/', "")
        val targetImports = Regex("""^\s*import\s+([A-Za-z0-9_.*]+)""", RegexOption.MULTILINE)
            .findAll(target.content)
            .map { it.groupValues[1].substringAfterLast('.') }
            .filter { it.length >= 3 && it != "*" }
            .toSet()
        val targetRelImports = JS_RELATIVE_IMPORT_REGEX.findAll(target.content)
            .map { it.groupValues[1].substringAfterLast('/').substringBeforeLast('.') }
            .filter { it.length >= 2 }
            .toSet()
        val targetPkg = Regex("""^\s*package\s+([A-Za-z0-9_.]+)""", RegexOption.MULTILINE)
            .find(target.content)?.groupValues?.get(1)

        val scored = allFiles
            .filter { it.relativePath.lowercase() != targetLower }
            .map { candidate ->
                val lower = candidate.relativePath.lowercase()
                val baseName = candidate.relativePath.substringAfterLast('/').substringBeforeLast('.')
                var score = 0
                if (baseName in targetImports || baseName in targetRelImports) score += 10
                if (baseName.length >= 3 && target.content.contains(baseName)) score += 7
                if (targetPkg != null) {
                    val candPkg = Regex("""^\s*package\s+([A-Za-z0-9_.]+)""", RegexOption.MULTILINE)
                        .find(candidate.content)?.groupValues?.get(1)
                    if (candPkg == targetPkg) score += 5
                }
                if (lower.endsWith("libs.versions.toml") || lower.endsWith("build.gradle.kts") || lower.endsWith("package.json") || lower.endsWith("tsconfig.json")) score += 5
                if (lower.endsWith("androidmanifest.xml") || lower.endsWith("strings.xml") || lower.endsWith("themes.xml")) score += 4
                if (lower.substringBeforeLast('/', "") == targetDir) score += 3
                candidate to score
            }
            .filter { it.second > 0 }
            .sortedByDescending { it.second }

        val sb = StringBuilder()
        var remaining = maxTotalChars
        for ((file, _) in scored) {
            if (remaining <= 0) break
            val takeLimit = minOf(4_500, remaining)
            val snippet = file.content.take(takeLimit)
            sb.appendLine("--- ${file.relativePath} ---")
            sb.appendLine(snippet)
            sb.appendLine()
            remaining -= snippet.length
        }
        return sb.toString().trim()
    }

    suspend fun refineSingleFile(
        project: ProjectEntity,
        file: ProjectFileEntity,
        userInstruction: String,
        contractRegistry: String,
        projectTier: ProjectComplexityTier = ProjectComplexityTier.STANDARD,
        learningDirectiveBlock: String = "",
        onProgressChars: suspend (Int) -> Unit,
    ): String {
        val prompt = buildString {
            appendLine("=== REFINAMENTO DE ARQUIVO SOLICITADO PELO USUÁRIO ===")
            appendLine("Projeto: ${project.name} (${project.projectType})")
            appendLine("Arquivo alvo: ${file.relativePath} (${file.language})")
            appendLine("Responsabilidade: ${file.purpose}")
            if (learningDirectiveBlock.isNotBlank()) {
                appendLine()
                appendLine(learningDirectiveBlock.take(2_500))
            }
            appendLine()
            appendLine("Instrução do usuário:")
            appendLine(userInstruction)
            if (contractRegistry.isNotBlank()) {
                appendLine()
                appendLine("=== CONTRATOS DOS DEMAIS ARQUIVOS DO PROJETO ===")
                appendLine(contractRegistry.take(12_000))
            }
            appendLine()
            appendLine("=== CONTEÚDO ATUAL DO ARQUIVO ===")
            appendLine(file.content.take(28_000))
            appendLine()
            append("Entregue SOMENTE o conteúdo completo e atualizado de `${file.relativePath}`, mantendo total compatibilidade com os demais arquivos, sem crases de markdown.")
        }

        val raw = invokeForgeCode(prompt, onProgressChars, projectTier)

        var cleaned = stripOuterCodeFence(raw)
        if (cleaned.isBlank()) return file.content

        val blocking = sentinelGuardian.scanSingleSnippet(file.relativePath, cleaned).blockingFindings
        if (blocking.isNotEmpty()) {
            val healPrompt = buildString {
                appendLine("=== AUTO-CORREÇÃO SENTINEL NO REFINAMENTO ===")
                appendLine("Arquivo: ${file.relativePath}")
                appendLine("Bloqueios encontrados:")
                blocking.forEach { appendLine("- ${it.message} (${it.fixGuidance})") }
                appendLine()
                appendLine("Corrija mantendo apenas a mudança pedida pelo usuário, sem extras inventados:")
                appendLine(cleaned.take(28_000))
                append("Entregue SOMENTE o conteúdo corrigido de `${file.relativePath}`, sem crases de markdown.")
            }
            val healed = runCatching { invokeForgeCode(healPrompt, onProgressChars, projectTier) }
                .onFailure { if (it is CancellationException) throw it }
                .getOrNull()
                ?.let(::stripOuterCodeFence)
                .orEmpty()
            if (healed.isNotBlank()) {
                val remaining = sentinelGuardian.scanSingleSnippet(file.relativePath, healed).blockingFindings
                if (remaining.size < blocking.size) cleaned = healed
            }
        }
        val guardrailOut = safetyGuardrail.evaluateOutput(cleaned)
        if (guardrailOut.verdict == GuardrailVerdict.WARN_SANITIZED && guardrailOut.sanitizedText.isNotBlank()) {
            cleaned = guardrailOut.sanitizedText
        }
        return cleaned
    }

    fun buildContractSnippet(file: ProjectFileEntity): String {
        val lines = file.content.lineSequence()
        val picked = mutableListOf<String>()
        val lowerPath = file.relativePath.lowercase()

        if (lowerPath.endsWith(".xml")) {
            val keys = XML_KEY_REGEX.findAll(file.content).map { it.groupValues[1] }.take(40).toList()
            if (keys.isNotEmpty()) {
                picked.add("XML keys: ${keys.joinToString(", ")}")
            } else {
                lines.filter { it.contains("name=") || it.contains("package=") || it.contains("<activity") || it.contains("<service") }
                    .take(20)
                    .forEach { picked.add(it.trim().take(120)) }
            }
        } else if (lowerPath.endsWith(".toml") || lowerPath.endsWith(".gradle.kts") || lowerPath.endsWith("package.json") || lowerPath.endsWith("tsconfig.json")) {
            lines.map { it.trim() }
                .filter { it.isNotEmpty() && !it.startsWith("#") && !it.startsWith("//") }
                .take(44)
                .forEach { picked.add(it.take(130)) }
        } else {
            lines.filter { CONTRACT_LINE_REGEX.matches(it) }
                .take(44)
                .forEach { picked.add(it.trim().take(150)) }
        }

        if (picked.isEmpty()) {
            val preview = file.content.lineSequence().take(8).joinToString(" | ") { it.trim().take(70) }
            picked.add(preview)
        }
        return "[${file.relativePath}] (${file.lineCount}L)\n${picked.joinToString("\n")}"
    }

    fun buildFullContractRegistry(
        files: List<ProjectFileEntity>,
        maxTotalChars: Int = 20_000,
    ): String {
        val sb = StringBuilder()
        for (file in files) {
            val snippet = buildContractSnippet(file)
            if (sb.length + snippet.length + 2 > maxTotalChars) {
                sb.appendLine("… (+${files.size} arquivos no total)")
                break
            }
            sb.appendLine(snippet)
            sb.appendLine()
        }
        return sb.toString().trim()
    }

    fun buildDependencyExcerpts(
        dependsOn: List<String>,
        generatedFiles: Map<String, ProjectFileEntity>,
        maxTotalChars: Int = 22_000,
    ): String {
        if (dependsOn.isEmpty() || generatedFiles.isEmpty()) return ""
        val sb = StringBuilder()
        var remaining = maxTotalChars
        val seen = mutableSetOf<String>()
        for (dep in dependsOn) {
            if (remaining <= 0) break
            val key = dep.lowercase()
            if (!seen.add(key)) continue
            val matched = generatedFiles[key]
                ?: generatedFiles.values.firstOrNull {
                    it.relativePath.lowercase().endsWith("/$key") || it.relativePath.equals(dep, ignoreCase = true)
                }
                ?: continue
            val takeLimit = minOf(5_000, remaining)
            val excerpt = matched.content.take(takeLimit)
            sb.appendLine("--- ${matched.relativePath} ---")
            sb.appendLine(excerpt)
            if (matched.content.length > takeLimit) {
                sb.appendLine("/* … arquivo resumido para caber no contexto (${matched.content.length} chars) */")
            }
            sb.appendLine()
            remaining -= excerpt.length
        }
        return sb.toString().trim()
    }

    private fun validateSingleFileQuick(relativePath: String, content: String): List<String> {
        val issues = mutableListOf<String>()
        if (content.isBlank()) {
            issues.add("Arquivo vazio.")
            return issues
        }
        val lower = relativePath.lowercase()
        val isCLike = lower.endsWith(".kt") || lower.endsWith(".java") ||
            lower.endsWith(".kts") || lower.endsWith(".js") || lower.endsWith(".mjs") ||
            lower.endsWith(".ts") || lower.endsWith(".tsx") || lower.endsWith(".jsx") ||
            lower.endsWith(".css") || lower.endsWith(".scss") || lower.endsWith(".rs") ||
            lower.endsWith(".cs") || lower.endsWith(".cpp") || lower.endsWith(".cc") ||
            lower.endsWith(".c") || lower.endsWith(".h") || lower.endsWith(".hpp") ||
            lower.endsWith(".go") || lower.endsWith(".swift")
        if (isCLike) {
            issues += checkCodeSyntaxAndDelimiters(relativePath, content, isPython = false)
            if (TODO_CODE_MARKER_REGEX.containsMatchIn(content) || TODO_OMISSION_REGEX.containsMatchIn(content)) {
                issues.add("Contém marcador TODO/FIXME/stub/código omitido.")
            }
        } else if (lower.endsWith(".py")) {
            issues += checkCodeSyntaxAndDelimiters(relativePath, content, isPython = true)
            if (TODO_CODE_MARKER_REGEX.containsMatchIn(content) || TODO_OMISSION_REGEX.containsMatchIn(content)) {
                issues.add("Contém marcador TODO/FIXME/stub/código omitido.")
            }
        } else if (lower.endsWith(".json")) {
            val trimmed = content.trim()
            val validJson = if (trimmed.startsWith("[")) {
                runCatching { org.json.JSONArray(trimmed) }.isSuccess
            } else {
                runCatching { JSONObject(trimmed) }.isSuccess
            }
            if (!validJson) {
                issues.add("JSON inválido ou truncado.")
            }
        } else if (lower.endsWith(".xml")) {
            val xmlErr = validateXmlWellFormed(content)
            if (xmlErr != null) {
                issues.add("XML malformado: $xmlErr")
            }
        } else if (lower.endsWith(".html") || lower.endsWith(".htm")) {
            val sOpen = Regex("<script\\b", RegexOption.IGNORE_CASE).findAll(content).count()
            val sClose = Regex("</script>", RegexOption.IGNORE_CASE).findAll(content).count()
            if (sOpen != sClose) issues.add("Tags <script> desbalanceadas ($sOpen vs $sClose).")
            val stOpen = Regex("<style\\b", RegexOption.IGNORE_CASE).findAll(content).count()
            val stClose = Regex("</style>", RegexOption.IGNORE_CASE).findAll(content).count()
            if (stOpen != stClose) issues.add("Tags <style> desbalanceadas ($stOpen vs $stClose).")
            Regex("<script\\b[^>]*>([\\s\\S]*?)</script>", RegexOption.IGNORE_CASE)
                .findAll(content)
                .forEachIndexed { idx, match ->
                    issues += checkCodeSyntaxAndDelimiters("$relativePath<script#${idx + 1}>", match.groupValues[1], isPython = false)
                }
        }
        if (content.trimEnd().endsWith("```")) {
            issues.add("Termina com cerca de markdown residual.")
        }
        return issues.distinct()
    }

    private fun validateXmlWellFormed(xml: String): String? {
        return runCatching {
            val factory = javax.xml.parsers.DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = false
                runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
                runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
                runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
                isExpandEntityReferences = false
            }
            val builder = factory.newDocumentBuilder()
            builder.parse(org.xml.sax.InputSource(java.io.StringReader(xml)))
            null
        }.getOrElse { err ->
            err.message?.lineSequence()?.firstOrNull()?.take(140) ?: "erro de sintaxe XML"
        }
    }

    /**
     * Lexer-aware delimiter, string, and block-comment verifier that ignores delimiters
     * inside string literals and comments so false positives stay near zero.
     */
    private fun checkCodeSyntaxAndDelimiters(
        label: String,
        code: String,
        isPython: Boolean,
    ): List<String> {
        val issues = mutableListOf<String>()
        var braces = 0
        var parens = 0
        var brackets = 0
        var i = 0
        val n = code.length
        var inLineComment = false
        var inBlockComment = false
        var stringChar: Char? = null
        var inTripleQuote = false

        while (i < n) {
            val c = code[i]
            val next = if (i + 1 < n) code[i + 1] else '\u0000'
            val next2 = if (i + 2 < n) code[i + 2] else '\u0000'

            if (inLineComment) {
                if (c == '\n') inLineComment = false
                i++
                continue
            }
            if (inBlockComment) {
                if (c == '*' && next == '/') {
                    inBlockComment = false
                    i += 2
                } else {
                    i++
                }
                continue
            }
            if (stringChar != null) {
                if (inTripleQuote) {
                    if (c == stringChar && next == stringChar && next2 == stringChar) {
                        stringChar = null
                        inTripleQuote = false
                        i += 3
                    } else {
                        i++
                    }
                } else if (c == '\\') {
                    i += 2
                } else if (c == stringChar) {
                    stringChar = null
                    i++
                } else if (c == '\n' && stringChar != '`') {
                    // Single-line string never closed before newline (skip regex/char quirks safely)
                    stringChar = null
                    i++
                } else {
                    i++
                }
                continue
            }

            if (isPython) {
                if (c == '#') {
                    inLineComment = true
                    i++
                    continue
                }
            } else {
                if (c == '/' && next == '/') {
                    inLineComment = true
                    i += 2
                    continue
                }
                if (c == '/' && next == '*') {
                    inBlockComment = true
                    i += 2
                    continue
                }
            }

            if ((c == '"' || c == '\'') && next == c && next2 == c) {
                stringChar = c
                inTripleQuote = true
                i += 3
                continue
            }
            if (c == '"' || c == '`' || (c == '\'' && (isPython || label.endsWith(".js", true) || label.endsWith(".ts", true) || label.endsWith(".tsx", true) || label.endsWith(".jsx", true) || label.endsWith(".css", true)))) {
                stringChar = c
                inTripleQuote = false
                i++
                continue
            }
            if (c == '\'' && !isPython) {
                // Skip simple Kotlin/Java char literals like '{', '\n', '\''
                if (next == '\\' && i + 3 < n && code[i + 3] == '\'') {
                    i += 4
                    continue
                } else if (i + 2 < n && code[i + 2] == '\'') {
                    i += 3
                    continue
                }
            }

            when (c) {
                '{' -> braces++
                '}' -> braces--
                '(' -> parens++
                ')' -> parens--
                '[' -> brackets++
                ']' -> brackets--
            }
            i++
        }

        if (inBlockComment) issues.add("$label: comentário de bloco /* ... */ não fechado.")
        if (stringChar != null && inTripleQuote) issues.add("$label: string multilinha não fechada (possível truncamento).")
        if (braces != 0) issues.add("$label: chaves desbalanceadas (saldo=$braces).")
        if (parens != 0) issues.add("$label: parênteses desbalanceados (saldo=$parens).")
        if (brackets != 0) issues.add("$label: colchetes desbalanceados (saldo=$brackets).")
        return issues
    }

    private fun resolveRelativeImportExists(fromPath: String, relImport: String, lowerPaths: Set<String>): Boolean {
        val fromDir = fromPath.replace('\\', '/').substringBeforeLast('/', "")
        val baseParts = if (fromDir.isBlank()) mutableListOf() else fromDir.split('/').toMutableList()
        relImport.split('/').forEach { part ->
            when (part) {
                ".", "" -> Unit
                ".." -> if (baseParts.isNotEmpty()) baseParts.removeAt(baseParts.lastIndex)
                else -> baseParts.add(part)
            }
        }
        val normalized = baseParts.joinToString("/").lowercase()
        val candidates = listOf(
            normalized,
            "$normalized.ts",
            "$normalized.tsx",
            "$normalized.js",
            "$normalized.jsx",
            "$normalized.mjs",
            "$normalized.json",
            "$normalized.css",
            "$normalized/index.ts",
            "$normalized/index.tsx",
            "$normalized/index.js",
            "$normalized/index.jsx",
        )
        return candidates.any { it in lowerPaths }
    }

    fun runStaticSanityChecks(files: List<ProjectFileEntity>): List<String> {
        val warnings = mutableListOf<String>()
        val xmlStringKeys = mutableSetOf<String>()
        val xmlColorKeys = mutableSetOf<String>()
        val duplicateXmlKeys = mutableListOf<String>()
        val kotlinDeclMap = mutableMapOf<String, MutableList<String>>()
        val lowerPaths = files.map { it.relativePath.replace('\\', '/').lowercase() }.toSet()

        files.filter { it.relativePath.lowercase().contains("/res/values/") && it.relativePath.lowercase().endsWith(".xml") }
            .forEach { resFile ->
                Regex("<string\\s+name=\"([^\"]+)\"").findAll(resFile.content).forEach {
                    val key = it.groupValues[1]
                    if (!xmlStringKeys.add(key)) duplicateXmlKeys.add("string:$key (${resFile.relativePath})")
                }
                Regex("<color\\s+name=\"([^\"]+)\"").findAll(resFile.content).forEach {
                    val key = it.groupValues[1]
                    if (!xmlColorKeys.add(key)) duplicateXmlKeys.add("color:$key (${resFile.relativePath})")
                }
            }
        duplicateXmlKeys.take(6).forEach { warnings.add("Chave XML duplicada: $it.") }

        for (f in files) {
            if (f.content.isBlank()) {
                warnings.add("${f.relativePath}: arquivo vazio.")
                continue
            }
            val lower = f.relativePath.lowercase()
            warnings += validateSingleFileQuick(f.relativePath, f.content)

            // JS/TS/React relative import resolution
            if (lower.endsWith(".ts") || lower.endsWith(".tsx") || lower.endsWith(".js") || lower.endsWith(".jsx") || lower.endsWith(".mjs")) {
                val missingImports = JS_RELATIVE_IMPORT_REGEX.findAll(f.content)
                    .map { it.groupValues[1] }
                    .distinct()
                    .filterNot { resolveRelativeImportExists(f.relativePath, it, lowerPaths) }
                    .take(5)
                    .toList()
                if (missingImports.isNotEmpty()) {
                    warnings.add("${f.relativePath}: imports relativos sem arquivo correspondente (${missingImports.joinToString(", ")}).")
                }
            }

            // Track duplicate top-level Kotlin class/interface/object in the same package
            if (lower.endsWith(".kt")) {
                val pkg = Regex("""^\s*package\s+([A-Za-z0-9_.]+)""", RegexOption.MULTILINE)
                    .find(f.content)?.groupValues?.get(1).orEmpty()
                KOTLIN_TOP_LEVEL_DECL_REGEX.findAll(f.content).forEach { m ->
                    val symbol = m.groupValues[1]
                    val key = "$pkg.$symbol"
                    kotlinDeclMap.getOrPut(key) { mutableListOf() }.add(f.relativePath)
                }
            }

            if ((lower.endsWith(".kt") || lower.endsWith(".java")) && xmlStringKeys.isNotEmpty()) {
                val missingStrings = Regex("R\\.string\\.([a-zA-Z0-9_]+)")
                    .findAll(f.content)
                    .map { it.groupValues[1] }
                    .filterNot { it in xmlStringKeys }
                    .distinct()
                    .take(4)
                    .toList()
                if (missingStrings.isNotEmpty()) {
                    warnings.add("${f.relativePath}: R.string ausente em XML (${missingStrings.joinToString(", ")}).")
                }
            }
            if ((lower.endsWith(".kt") || lower.endsWith(".java")) && xmlColorKeys.isNotEmpty()) {
                val missingColors = Regex("R\\.color\\.([a-zA-Z0-9_]+)")
                    .findAll(f.content)
                    .map { it.groupValues[1] }
                    .filterNot { it in xmlColorKeys }
                    .distinct()
                    .take(4)
                    .toList()
                if (missingColors.isNotEmpty()) {
                    warnings.add("${f.relativePath}: R.color ausente em XML (${missingColors.joinToString(", ")}).")
                }
            }
            if (lower.endsWith("androidmanifest.xml")) {
                val activities = Regex("android:name=\"\\.?([A-Za-z0-9_.]+Activity)\"")
                    .findAll(f.content)
                    .map { it.groupValues[1].substringAfterLast('.') }
                    .distinct()
                    .toList()
                activities.forEach { actName ->
                    val exists = lowerPaths.any {
                        it.endsWith("/${actName.lowercase()}.kt") || it.endsWith("/${actName.lowercase()}.java")
                    }
                    if (!exists) {
                        warnings.add("${f.relativePath}: declara Activity '$actName' sem arquivo fonte correspondente.")
                    }
                }
            }
        }

        kotlinDeclMap.filter { it.value.distinct().size > 1 }.entries.take(5).forEach { (symbol, paths) ->
            warnings.add("Declaração Kotlin duplicada `$symbol` em: ${paths.distinct().joinToString(", ")}.")
        }

        // Verify local HTML preview asset references resolve inside the project
        val preview = ProjectHtmlBundler.bundleForPreview(files)
        if (preview != null && preview.missingRefs.isNotEmpty()) {
            warnings.add("${preview.entryPath}: referências locais ausentes (${preview.missingRefs.take(5).joinToString(", ")}).")
        }

        // Run deep compiler-grade checks for Android / Gradle / Compose projects
        val androidReport = AndroidProjectValidator.validate(files)
        if (androidReport.isAndroidProject) {
            androidReport.criticalIssues.forEach { warnings.add("[Android/APK] $it") }
            androidReport.warnings.forEach { warnings.add("[Android] $it") }
        }
        return warnings.distinct()
    }

    fun stripOuterCodeFence(raw: String): String {
        val trimmed = raw.trim()
        if (!trimmed.startsWith("```")) return trimmed
        val firstNewline = trimmed.indexOf('\n')
        if (firstNewline < 0) return trimmed
        val afterOpening = trimmed.substring(firstNewline + 1)
        val lastFence = afterOpening.lastIndexOf("```")
        return if (lastFence >= 0 && afterOpening.substring(lastFence + 3).isBlank()) {
            afterOpening.substring(0, lastFence).trimEnd()
        } else {
            trimmed
        }
    }

    private fun inferLanguageFromPath(path: String): String {
        return when (path.substringAfterLast('.', "").lowercase()) {
            "kt", "kts" -> "kotlin"
            "java" -> "java"
            "xml" -> "xml"
            "toml" -> "toml"
            "json" -> "json"
            "ts", "tsx" -> "typescript"
            "js", "jsx", "mjs" -> "javascript"
            "html", "htm" -> "html"
            "css", "scss" -> "css"
            "py" -> "python"
            "rs" -> "rust"
            "go" -> "go"
            "cs" -> "csharp"
            "cpp", "cc", "h", "hpp" -> "cpp"
            "c" -> "c"
            "md" -> "markdown"
            "yaml", "yml" -> "yaml"
            "sh" -> "shell"
            "sql" -> "sql"
            "properties" -> "properties"
            else -> "text"
        }
    }
}
