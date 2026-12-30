package com.example.ai

import com.example.data.ProjectFileEntity

/**
 * Pure deterministic static analysis rules for Escudo Sentinel.
 * Zero AI hallucination: flags concrete security, logic, runtime/concurrency,
 * maintainability/bloat, and UX/accessibility defects directly from source text.
 */
object SentinelStaticRules {

    fun scanFiles(files: List<ProjectFileEntity>): SentinelScanResult {
        val findings = mutableListOf<SentinelFinding>()
        for (file in files) {
            findings += scanSnippetInternal(file.relativePath, file.content)
        }
        findings += detectCrossFileDuplication(files)
        return SentinelScanResult(
            findings.distinctBy { "${normalizePath(it.filePath)}|${it.lineHint}|${it.message}" }
        )
    }

    fun scanSnippet(path: String, code: String): SentinelScanResult {
        return SentinelScanResult(
            scanSnippetInternal(path, code)
                .distinctBy { "${normalizePath(it.filePath)}|${it.lineHint}|${it.message}" }
        )
    }

    internal fun normalizePath(path: String): String =
        path.replace('\\', '/').trim().removePrefix("./").lowercase()

    private fun scanSnippetInternal(path: String, code: String): List<SentinelFinding> {
        if (code.isBlank()) return emptyList()
        val lowerPath = path.lowercase()
        if (lowerPath.endsWith(".md") || lowerPath.endsWith(".txt") || lowerPath.endsWith(".lock")) {
            return emptyList()
        }
        val findings = mutableListOf<SentinelFinding>()
        val lines = code.lines()
        val isManifest = lowerPath.endsWith("androidmanifest.xml")
        val isKotlin = lowerPath.endsWith(".kt") || lowerPath.endsWith(".kts")
        val isJava = lowerPath.endsWith(".java")
        val isPython = lowerPath.endsWith(".py")
        val isPhp = lowerPath.endsWith(".php")
        val isSql = lowerPath.endsWith(".sql")
        val isCCpp = lowerPath.endsWith(".c") || lowerPath.endsWith(".cpp") || lowerPath.endsWith(".cc") || lowerPath.endsWith(".h") || lowerPath.endsWith(".hpp")
        val isHtml = lowerPath.endsWith(".html") || lowerPath.endsWith(".htm") || lowerPath.endsWith(".vue") || lowerPath.endsWith(".svelte")
        val isJsTs = lowerPath.endsWith(".js") || lowerPath.endsWith(".mjs") ||
            lowerPath.endsWith(".ts") || lowerPath.endsWith(".tsx") || lowerPath.endsWith(".jsx")
        val isWebScript = isHtml || isJsTs
        val isCode = isKotlin || isJava || isWebScript || isPython || isPhp || isCCpp || isSql ||
            lowerPath.endsWith(".go") || lowerPath.endsWith(".rs") ||
            lowerPath.endsWith(".cs") || lowerPath.endsWith(".rb") || lowerPath.endsWith(".swift")
        val isTestFile = lowerPath.contains("/test/") || lowerPath.contains("test.") ||
            lowerPath.endsWith("test.kt") || lowerPath.endsWith("spec.ts") || lowerPath.endsWith("spec.js") ||
            lowerPath.endsWith("_test.py") || lowerPath.endsWith("_test.go")

        if (isManifest) {
            scanAndroidManifest(path, code, lines, findings)
            return findings
        }

        // 1. Secret & credential checks (comment-aware)
        if (!isTestFile) {
            scanSecrets(path, lines, isPython, isHtml, findings)
        }

        if (isCode) {
            scanCodeLines(path, lines, isKotlin, isPython, isPhp, isCCpp, isSql, isWebScript, isJsTs, isHtml, isTestFile, code, findings)
            scanStructuralLogic(path, code, lines, isKotlin, isJsTs, isHtml, isPython, isSql, isTestFile, findings)
        }

        // 2. UX & Accessibility checks
        if (isHtml) scanHtmlUxAndSecurity(path, code, findings)
        if (isKotlin && code.contains("@Composable")) scanComposeAccessibilityAndState(path, code, findings)

        return findings
    }

    private fun scanAndroidManifest(path: String, fullCode: String, lines: List<String>, findings: MutableList<SentinelFinding>) {
        lines.forEachIndexed { idx, line ->
            val lineNo = idx + 1
            if (line.contains("android:usesCleartextTraffic=\"true\"")) {
                findings += SentinelFinding(
                    SentinelCategory.SECURITY, SentinelSeverity.BLOCKING, path, lineNo,
                    "Tráfego HTTP sem criptografia liberado no Manifest.",
                    "Remova usesCleartextTraffic=\"true\" ou restrinja apenas a domínios locais de desenvolvimento.",
                )
            }
            if (line.contains("android:debuggable=\"true\"")) {
                findings += SentinelFinding(
                    SentinelCategory.SECURITY, SentinelSeverity.BLOCKING, path, lineNo,
                    "Aplicativo marcado manualmente como debuggable no Manifest.",
                    "Remova android:debuggable=\"true\" para que builds finais não fiquem expostos.",
                )
            }
            if (BROAD_STORAGE_PERM_REGEX.containsMatchIn(line)) {
                findings += SentinelFinding(
                    SentinelCategory.SECURITY, SentinelSeverity.WARNING, path, lineNo,
                    "Permissão ampla de armazenamento legado declarada.",
                    "Prefira o seletor nativo de arquivos/mídia sem pedir acesso amplo ao aparelho.",
                )
            }
        }
        // Check exported services/receivers without permission guard
        EXPORTED_SERVICE_RECEIVER_REGEX.findAll(fullCode).forEach { m ->
            val tag = m.value
            if (tag.contains("android:exported=\"true\"") &&
                !tag.contains("android:permission=") &&
                !tag.contains("ACTION_BOOT_COMPLETED")
            ) {
                val lineNo = fullCode.substring(0, m.range.first).count { it == '\n' } + 1
                val kind = if (tag.startsWith("<service", ignoreCase = true)) "service" else "receiver"
                findings += SentinelFinding(
                    SentinelCategory.SECURITY, SentinelSeverity.WARNING, path, lineNo,
                    "Componente <$kind> exportado sem permissão explícita.",
                    "Defina android:exported=\"false\" ou proteja com android:permission quando outro app precisar acessá-lo.",
                )
            }
        }
    }

    private fun scanSecrets(
        path: String,
        lines: List<String>,
        isPython: Boolean,
        isHtml: Boolean,
        findings: MutableList<SentinelFinding>,
    ) {
        var inBlockComment = false
        var inHtmlComment = false
        lines.forEachIndexed { idx, line ->
            val lineNo = idx + 1
            val trimmed = line.trim()
            if (inBlockComment) {
                if (trimmed.contains("*/")) inBlockComment = false
                return@forEachIndexed
            }
            if (inHtmlComment) {
                if (trimmed.contains("-->")) inHtmlComment = false
                return@forEachIndexed
            }
            if (isHtml && trimmed.startsWith("<!--")) {
                if (!trimmed.contains("-->")) inHtmlComment = true
                return@forEachIndexed
            }
            if (trimmed.startsWith("/*")) {
                if (!trimmed.contains("*/")) inBlockComment = true
                return@forEachIndexed
            }
            if (trimmed.startsWith("//") || trimmed.startsWith("*") || (isPython && trimmed.startsWith("#"))) {
                return@forEachIndexed
            }
            if (KNOWN_SECRET_TOKEN_REGEX.containsMatchIn(line) || HARDCODED_JWT_REGEX.containsMatchIn(line)) {
                findings += SentinelFinding(
                    SentinelCategory.SECURITY, SentinelSeverity.BLOCKING, path, lineNo,
                    "Possível chave, token ou credencial fixa escrita diretamente no código.",
                    "Remova o valor fixo e leia a credencial por variável de ambiente ou armazenamento seguro.",
                )
            } else if (HARDCODED_CREDENTIAL_REGEX.containsMatchIn(line) && !SAFE_SECRET_EXCLUSION_REGEX.containsMatchIn(line)) {
                findings += SentinelFinding(
                    SentinelCategory.SECURITY, SentinelSeverity.BLOCKING, path, lineNo,
                    "Credencial ou senha aparentemente fixa no código.",
                    "Carregue valores sensíveis de configuração segura em tempo de execução.",
                )
            }
        }
    }

    private fun scanCodeLines(
        path: String,
        lines: List<String>,
        isKotlin: Boolean,
        isPython: Boolean,
        isPhp: Boolean,
        isCCpp: Boolean,
        isSql: Boolean,
        isWebScript: Boolean,
        isJsTs: Boolean,
        isHtml: Boolean,
        isTestFile: Boolean,
        fullCode: String,
        findings: MutableList<SentinelFinding>,
    ) {
        var forceUnwrapCount = 0
        var consoleLogCount = 0
        var printlnCount = 0
        var inBlockComment = false
        var inHtmlComment = false

        lines.forEachIndexed { idx, line ->
            val lineNo = idx + 1
            val trimmed = line.trim()

            // Always check omission markers even inside comments (so "// resto do código" & "// TODO:" are caught)
            if (COMMENT_TODO_MARKER_REGEX.containsMatchIn(line) || COMMENT_OMISSION_MARKER_REGEX.containsMatchIn(line)) {
                findings += SentinelFinding(
                    SentinelCategory.LOGIC, SentinelSeverity.BLOCKING, path, lineNo,
                    "Trecho inacabado ou comentário indicando código omitido.",
                    "Implemente a lógica completa no lugar do marcador de omissão/TODO.",
                )
            }

            if (inBlockComment) {
                if (trimmed.contains("*/")) inBlockComment = false
                return@forEachIndexed
            }
            if (inHtmlComment) {
                if (trimmed.contains("-->")) inHtmlComment = false
                return@forEachIndexed
            }
            if (isHtml && trimmed.startsWith("<!--")) {
                if (!trimmed.contains("-->")) inHtmlComment = true
                return@forEachIndexed
            }
            if (trimmed.startsWith("/*")) {
                if (!trimmed.contains("*/")) inBlockComment = true
                return@forEachIndexed
            }
            if (trimmed.startsWith("//") || trimmed.startsWith("*") || (isPython && trimmed.startsWith("#")) || (isSql && trimmed.startsWith("--"))) {
                return@forEachIndexed
            }

            // Code-level stubs (case-sensitive so Portuguese "todo"/"Todo" is never falsely flagged)
            if (CODE_STUB_MARKER_REGEX.containsMatchIn(line)) {
                findings += SentinelFinding(
                    SentinelCategory.LOGIC, SentinelSeverity.BLOCKING, path, lineNo,
                    "Trecho inacabado ou stub não implementado encontrado.",
                    "Implemente a lógica real completa sem deixar stubs ou NotImplementedError.",
                )
            }

            if (SQL_DYNAMIC_QUERY_REGEX.containsMatchIn(line) || SQL_INTERPOLATION_CALL_REGEX.containsMatchIn(line)) {
                findings += SentinelFinding(
                    SentinelCategory.SECURITY, SentinelSeverity.BLOCKING, path, lineNo,
                    "Consulta de banco montada por concatenação ou interpolação de texto.",
                    "Use consulta parametrizada (placeholders preparados) em vez de juntar texto do usuário.",
                )
            }
            if (CMD_EXEC_DYNAMIC_REGEX.containsMatchIn(line) || (isPhp && PHP_EXEC_REGEX.containsMatchIn(line)) || (isPython && line.contains("os.popen("))) {
                findings += SentinelFinding(
                    SentinelCategory.SECURITY, SentinelSeverity.BLOCKING, path, lineNo,
                    "Execução direta de comando do sistema com risco de injeção.",
                    "Evite shell com texto interpolado; use lista fixa de argumentos e validação estrita.",
                )
            }
            if (UNSAFE_HTML_REGEX.containsMatchIn(line) && !STATIC_EMPTY_HTML_REGEX.containsMatchIn(line)) {
                findings += SentinelFinding(
                    SentinelCategory.SECURITY, SentinelSeverity.BLOCKING, path, lineNo,
                    "Inserção dinâmica de HTML bruto com risco de execução de script indevido.",
                    "Use textContent ou criação segura de elementos DOM, ou sanitize rigorosamente antes de inserir.",
                )
            }
            if (isJsTs && REFLECTED_RESPONSE_XSS_REGEX.containsMatchIn(line)) {
                findings += SentinelFinding(
                    SentinelCategory.SECURITY, SentinelSeverity.BLOCKING, path, lineNo,
                    "Resposta HTTP envia entrada do usuário diretamente sem escape.",
                    "Retorne JSON ou escape/sanitize o texto antes de enviar HTML na resposta.",
                )
            }
            if (isJsTs && UNSAFE_SERVER_FETCH_REGEX.containsMatchIn(line)) {
                findings += SentinelFinding(
                    SentinelCategory.SECURITY, SentinelSeverity.BLOCKING, path, lineNo,
                    "Requisição de rede usa endereço vindo diretamente do pedido do usuário.",
                    "Valide o domínio contra lista permitida e bloqueie IPs privados/internos antes de buscar.",
                )
            }
            if (isJsTs && UNSAFE_JWT_DECODE_AUTH_REGEX.containsMatchIn(line)) {
                findings += SentinelFinding(
                    SentinelCategory.SECURITY, SentinelSeverity.BLOCKING, path, lineNo,
                    "jwt.decode() usado em fluxo de autenticação/verificação sem checar assinatura.",
                    "Use jwt.verify() com chave segura e lista explícita de algoritmos aceitos.",
                )
            }
            if (isJsTs && UNSAFE_REGEX_INPUT_REGEX.containsMatchIn(line)) {
                findings += SentinelFinding(
                    SentinelCategory.SECURITY, SentinelSeverity.WARNING, path, lineNo,
                    "Expressão regular dinâmica criada com entrada externa (risco de travamento).",
                    "Escape caracteres especiais ou prefira comparação simples com includes/startsWith.",
                )
            }
            if (UNSAFE_EVAL_REGEX.containsMatchIn(line)) {
                findings += SentinelFinding(
                    SentinelCategory.SECURITY, SentinelSeverity.BLOCKING, path, lineNo,
                    "Uso de execução dinâmica de texto como código (eval/Function).",
                    "Substitua por lógica explícita, JSON.parse protegido ou mapa seguro de operações.",
                )
            }
            if (UNSAFE_URL_SCHEME_REGEX.containsMatchIn(line)) {
                findings += SentinelFinding(
                    SentinelCategory.SECURITY, SentinelSeverity.BLOCKING, path, lineNo,
                    "Link ou esquema executável inseguro (javascript:/vbscript:/data:text/html).",
                    "Permita apenas esquemas seguros (https:, http:, mailto:) validados antes de usar.",
                )
            }
            if (INTERNAL_METADATA_REGEX.containsMatchIn(line)) {
                findings += SentinelFinding(
                    SentinelCategory.SECURITY, SentinelSeverity.BLOCKING, path, lineNo,
                    "Chamada direta a endereço interno sensível de nuvem/metadados.",
                    "Bloqueie IPs privados/loopback/metadados e valide o destino contra lista permitida.",
                )
            }
            if (LOCAL_STORAGE_SECRET_REGEX.containsMatchIn(line)) {
                findings += SentinelFinding(
                    SentinelCategory.SECURITY, SentinelSeverity.BLOCKING, path, lineNo,
                    "Token ou credencial de sessão salvo em localStorage acessível por scripts.",
                    "Use armazenamento seguro do sistema ou cookie HttpOnly/Secure/SameSite no servidor.",
                )
            }
            if (DISABLED_TLS_REGEX.containsMatchIn(line)) {
                findings += SentinelFinding(
                    SentinelCategory.SECURITY, SentinelSeverity.BLOCKING, path, lineNo,
                    "Verificação de certificado TLS desabilitada.",
                    "Mantenha a validação padrão de certificados HTTPS sempre ativa.",
                )
            }
            if (PATH_TRAVERSAL_LITERAL_REGEX.containsMatchIn(line) &&
                !fullCode.contains("canonical", ignoreCase = true) &&
                !fullCode.contains("normalize", ignoreCase = true) &&
                !fullCode.contains("realpath", ignoreCase = true)
            ) {
                findings += SentinelFinding(
                    SentinelCategory.SECURITY, SentinelSeverity.BLOCKING, path, lineNo,
                    "Acesso a arquivo com possível travessia de pasta ('../') sem validação de diretório base.",
                    "Resolva o caminho canônico/normalizado e confirme que permanece dentro da pasta permitida.",
                )
            }
            if (isWebScript && WILDCARD_POST_MESSAGE_REGEX.containsMatchIn(line)) {
                findings += SentinelFinding(
                    SentinelCategory.SECURITY, SentinelSeverity.WARNING, path, lineNo,
                    "Uso de postMessage com origem '*' aberta.",
                    "Informe explicitamente a origem confiável esperada em vez de '*'.",
                )
            }
            if (isWebScript && PROTOTYPE_POLLUTION_REGEX.containsMatchIn(line)) {
                findings += SentinelFinding(
                    SentinelCategory.SECURITY, SentinelSeverity.BLOCKING, path, lineNo,
                    "Acesso direto a __proto__ ou constructor.prototype com risco de poluição de objeto.",
                    "Use Object.create(null) ou valide/rejeite chaves perigosas antes de mesclar objetos.",
                )
            }
            if (INSECURE_RANDOM_FOR_SECRET_REGEX.containsMatchIn(line) && !isTestFile) {
                findings += SentinelFinding(
                    SentinelCategory.SECURITY, SentinelSeverity.BLOCKING, path, lineNo,
                    "Gerador aleatório previsível usado em contexto sensível (token/código/senha).",
                    "Use gerador criptográfico seguro (SecureRandom, crypto.getRandomValues ou secrets).",
                )
            }
            if (isPython && PYTHON_UNSAFE_DESERIALIZE_REGEX.containsMatchIn(line)) {
                findings += SentinelFinding(
                    SentinelCategory.SECURITY, SentinelSeverity.BLOCKING, path, lineNo,
                    "Desserialização ou carga YAML insegura em Python.",
                    "Prefira json.loads ou yaml.safe_load em vez de pickle.loads/yaml.load sem SafeLoader.",
                )
            }
            if (isPython && !isTestFile && PYTHON_DEBUG_TRUE_REGEX.containsMatchIn(line)) {
                findings += SentinelFinding(
                    SentinelCategory.SECURITY, SentinelSeverity.WARNING, path, lineNo,
                    "Modo DEBUG = True fixo em arquivo Python.",
                    "Leia o modo debug de variável de ambiente e mantenha falso por padrão em produção.",
                )
            }
            if (isCCpp && UNSAFE_C_FUNC_REGEX.containsMatchIn(line)) {
                findings += SentinelFinding(
                    SentinelCategory.SECURITY, SentinelSeverity.BLOCKING, path, lineNo,
                    "Função C/C++ vulnerável a estouro de buffer (gets/strcpy/sprintf).",
                    "Use alternativas seguras com limite explícito (fgets, strncpy, snprintf).",
                )
            }
            if (isKotlin && line.contains("setAllowFileAccessFromFileURLs(true)")) {
                findings += SentinelFinding(
                    SentinelCategory.SECURITY, SentinelSeverity.BLOCKING, path, lineNo,
                    "WebView permite leitura cruzada de arquivos locais a partir de file://.",
                    "Defina allowFileAccessFromFileURLs = false e use conteúdo seguro.",
                )
            }
            if (isKotlin && !isTestFile && line.contains("GlobalScope.launch")) {
                findings += SentinelFinding(
                    SentinelCategory.LOGIC, SentinelSeverity.WARNING, path, lineNo,
                    "Uso de GlobalScope.launch pode causar vazamento de tarefas fora do ciclo de vida.",
                    "Prefira viewModelScope, lifecycleScope ou um CoroutineScope gerenciado.",
                )
            }
            if (isKotlin && !isTestFile && line.contains("runBlocking")) {
                findings += SentinelFinding(
                    SentinelCategory.LOGIC, SentinelSeverity.WARNING, path, lineNo,
                    "Uso de runBlocking pode travar a thread principal do app.",
                    "Converta para função suspend e execute I/O em Dispatchers.IO.",
                )
            }
            if (isKotlin && !isTestFile && line.contains("!!")) {
                forceUnwrapCount += line.split("!!").size - 1
            }
            if (isKotlin && !isTestFile && line.contains("println(")) {
                printlnCount++
            }
            if (isJsTs && !isTestFile && line.contains("console.log(")) {
                consoleLogCount++
            }
            if ((isKotlin || line.contains("e.printStackTrace")) && line.contains("printStackTrace(")) {
                findings += SentinelFinding(
                    SentinelCategory.LOGIC, SentinelSeverity.WARNING, path, lineNo,
                    "printStackTrace() isolado pode esconder falhas sem retorno claro ao fluxo.",
                    "Registre com Log/logger apropriado e trate o estado de erro para o usuário.",
                )
            }
            if (WEAK_PASSWORD_HASH_REGEX.containsMatchIn(line)) {
                findings += SentinelFinding(
                    SentinelCategory.SECURITY, SentinelSeverity.BLOCKING, path, lineNo,
                    "Hash fraco (MD5/SHA-1) usado em contexto de senha.",
                    "Use algoritmo próprio para senhas (Argon2id, bcrypt ou scrypt).",
                )
            }
            if (PLAIN_PASSWORD_COMPARE_REGEX.containsMatchIn(line) && !isTestFile) {
                findings += SentinelFinding(
                    SentinelCategory.SECURITY, SentinelSeverity.WARNING, path, lineNo,
                    "Comparação direta de senha em texto simples detectada.",
                    "Armazene somente hash seguro e compare usando verificação em tempo constante.",
                )
            }
            if ((isSql || SQL_WRITE_STMT_REGEX.containsMatchIn(line)) && !isTestFile) {
                if (SQL_UNFILTERED_DELETE_UPDATE_REGEX.containsMatchIn(line) && !line.contains("WHERE", ignoreCase = true)) {
                    findings += SentinelFinding(
                        SentinelCategory.LOGIC, SentinelSeverity.WARNING, path, lineNo,
                        "Comando UPDATE ou DELETE sem cláusula WHERE visível na mesma linha.",
                        "Confirme se o filtro WHERE está aplicado para evitar alterar ou apagar toda a tabela.",
                    )
                }
            }
        }
        if (forceUnwrapCount >= 3) {
            findings += SentinelFinding(
                SentinelCategory.LOGIC, SentinelSeverity.WARNING, path, null,
                "Uso excessivo do operador '!!' ($forceUnwrapCount vezes), aumentando risco de crash por nulo.",
                "Troque por checagem segura (?.let, ?: return, requireNotNull com mensagem clara).",
            )
        }
        if (consoleLogCount >= 5) {
            findings += SentinelFinding(
                SentinelCategory.MAINTAINABILITY, SentinelSeverity.WARNING, path, null,
                "Muitas chamadas console.log() ($consoleLogCount) em arquivo de produção.",
                "Remova logs temporários de depuração ou use logger configurável.",
            )
        }
        if (printlnCount >= 3 && (path.contains("ui", ignoreCase = true) || path.contains("ViewModel"))) {
            findings += SentinelFinding(
                SentinelCategory.MAINTAINABILITY, SentinelSeverity.WARNING, path, null,
                "Chamadas println() ($printlnCount) em camada de interface/estado.",
                "Use Log.d/Log.w ou exiba feedback adequado na tela.",
            )
        }
    }

    private fun scanStructuralLogic(
        path: String,
        code: String,
        lines: List<String>,
        isKotlin: Boolean,
        isJsTs: Boolean,
        isHtml: Boolean,
        isPython: Boolean,
        isSql: Boolean,
        isTestFile: Boolean,
        findings: MutableList<SentinelFinding>,
    ) {
        if ((code.contains("Access-Control-Allow-Origin", ignoreCase = true) &&
                code.contains("*") &&
                code.contains("Allow-Credentials", ignoreCase = true) &&
                code.contains("true", ignoreCase = true)) ||
            WILDCARD_CORS_CREDENTIALS_REGEX.containsMatchIn(code)
        ) {
            findings += SentinelFinding(
                SentinelCategory.SECURITY, SentinelSeverity.BLOCKING, path, null,
                "CORS aberto para qualquer origem combinado com credenciais habilitadas.",
                "Liste apenas origens confiáveis explícitas ao enviar credenciais.",
            )
        }

        // Empty OR comment-only catch blocks silently swallow failures
        EMPTY_OR_COMMENT_CATCH_REGEX.findAll(code).take(3).forEach { m ->
            val lineNo = code.substring(0, m.range.first).count { it == '\n' } + 1
            findings += SentinelFinding(
                SentinelCategory.LOGIC, SentinelSeverity.BLOCKING, path, lineNo,
                "Bloco catch vazio (ou só com comentário) esconde falhas silenciosamente.",
                "Trate o erro de forma explícita, registre contexto seguro ou propague a falha.",
            )
        }

        if (isPython && PYTHON_BARE_EXCEPT_REGEX.containsMatchIn(code)) {
            findings += SentinelFinding(
                SentinelCategory.LOGIC, SentinelSeverity.BLOCKING, path, null,
                "Uso de except: genérico sem especificar exceção pode ocultar falhas graves.",
                "Capture exceções específicas (ex.: except ValueError as err:) e trate com clareza.",
            )
        }

        if (isKotlin && code.contains("suspend ") && !code.contains("CancellationException")) {
            if (CATCH_GENERIC_EXCEPTION_REGEX.containsMatchIn(code)) {
                findings += SentinelFinding(
                    SentinelCategory.LOGIC, SentinelSeverity.BLOCKING, path, null,
                    "Captura genérica de Exception em função suspend sem relançar CancellationException.",
                    "Adicione `catch (e: CancellationException) { throw e }` antes do catch genérico.",
                )
            } else if (code.contains("runCatching {") && !isTestFile) {
                findings += SentinelFinding(
                    SentinelCategory.LOGIC, SentinelSeverity.WARNING, path, null,
                    "Uso de runCatching em arquivo com função suspend sem checar CancellationException.",
                    "Relance CancellationException dentro de onFailure para não travar o cancelamento de coroutines.",
                )
            }
        }

        if ((isJsTs || isHtml) && code.contains("JSON.parse(") && !code.contains("try")) {
            findings += SentinelFinding(
                SentinelCategory.LOGIC, SentinelSeverity.WARNING, path, null,
                "Chamada JSON.parse() sem bloco try/catch pode quebrar o app com entrada malformada.",
                "Envolva o parse em try/catch e trate valores inválidos de forma amigável.",
            )
        }

        if (isJsTs && !isTestFile) {
            if (code.contains("setInterval(") && !code.contains("clearInterval")) {
                findings += SentinelFinding(
                    SentinelCategory.LOGIC, SentinelSeverity.WARNING, path, null,
                    "setInterval() criado sem clearInterval() correspondente (risco de vazamento).",
                    "Guarde o identificador do timer e limpe ao desmontar/encerrar o fluxo.",
                )
            }
            val addCount = ADD_EVENT_LISTENER_REGEX.findAll(code).count()
            if (addCount >= 2 && !code.contains("removeEventListener") && !code.contains("AbortController")) {
                findings += SentinelFinding(
                    SentinelCategory.MAINTAINABILITY, SentinelSeverity.WARNING, path, null,
                    "Listeners registrados sem limpeza explícita (removeEventListener/AbortController).",
                    "Adicione cleanup ao destruir a tela/componente para evitar listeners duplicados.",
                )
            }
            REACT_EFFECT_NO_CLEANUP_REGEX.findAll(code).take(2).forEach { m ->
                val body = m.value
                if (!body.contains("return () =>") && !body.contains("return function")) {
                    val lineNo = code.substring(0, m.range.first).count { it == '\n' } + 1
                    findings += SentinelFinding(
                        SentinelCategory.LOGIC, SentinelSeverity.WARNING, path, lineNo,
                        "useEffect registra timer ou listener sem função de limpeza no retorno.",
                        "Retorne uma função cleanup (ex.: return () => clearInterval(id)) dentro do useEffect.",
                    )
                }
            }
        }

        UNGUARDED_WHILE_TRUE_REGEX.findAll(code).forEach { m ->
            val body = m.groupValues[1]
            if (!body.contains("break") && !body.contains("return") && !body.contains("delay(") &&
                !body.contains("yield(") && !body.contains("sleep") && !body.contains("await")
            ) {
                val lineNo = code.substring(0, m.range.first).count { it == '\n' } + 1
                findings += SentinelFinding(
                    SentinelCategory.LOGIC, SentinelSeverity.BLOCKING, path, lineNo,
                    "Laço infinito sem condição de saída ou pausa explícita.",
                    "Adicione condição de parada segura, break/return ou pausa cooperativa.",
                )
            }
        }

        if (isSql) return

        // Maintainability / anti-bloat checks
        if (!isHtml && !isTestFile && lines.size > 650) {
            findings += SentinelFinding(
                SentinelCategory.MAINTAINABILITY, SentinelSeverity.WARNING, path, null,
                "Arquivo muito grande (${lines.size} linhas), dificultando leitura e revisão humana.",
                "Considere dividir responsabilidades em módulos menores e coesos.",
            )
        }
        val maxDepth = computeMaxBraceDepth(code)
        if (maxDepth >= 7 && !isHtml) {
            findings += SentinelFinding(
                SentinelCategory.MAINTAINABILITY, SentinelSeverity.WARNING, path, null,
                "Aninhamento muito profundo ($maxDepth níveis), dificultando leitura e manutenção.",
                "Use retornos antecipados e extraia funções pequenas com nome claro.",
            )
        }
        val longFn = findLongestFunctionLines(lines)
        if (longFn != null && longFn.second > 110 && !isHtml) {
            findings += SentinelFinding(
                SentinelCategory.MAINTAINABILITY, SentinelSeverity.WARNING, path, longFn.first,
                "Função muito longa (${longFn.second} linhas), aumentando risco de bug e dificuldade de manutenção.",
                "Divida em funções menores com responsabilidade única.",
            )
        }
    }

    private fun scanHtmlUxAndSecurity(path: String, code: String, findings: MutableList<SentinelFinding>) {
        val lowerHtml = code.lowercase()
        val isSinglePageComponent = path.lowercase().endsWith(".vue") || path.lowercase().endsWith(".svelte")
        if (!isSinglePageComponent && !lowerHtml.contains("viewport")) {
            findings += SentinelFinding(
                SentinelCategory.UX_ACCESSIBILITY, SentinelSeverity.BLOCKING, path, null,
                "Meta tag viewport ausente para adaptação mobile/desktop.",
                "Adicione <meta name=\"viewport\" content=\"width=device-width, initial-scale=1.0\"> no <head>.",
            )
        }
        if (!isSinglePageComponent && lowerHtml.contains("<html") && !HTML_LANG_REGEX.containsMatchIn(code)) {
            findings += SentinelFinding(
                SentinelCategory.UX_ACCESSIBILITY, SentinelSeverity.WARNING, path, null,
                "Tag <html> sem atributo lang para leitores de tela.",
                "Defina lang=\"pt-BR\" (ou o idioma principal da interface).",
            )
        }
        val unsafeBlankLinks = BLANK_TARGET_LINK_REGEX.findAll(code).count {
            !it.value.contains("noopener", ignoreCase = true)
        }
        if (unsafeBlankLinks > 0) {
            findings += SentinelFinding(
                SentinelCategory.SECURITY, SentinelSeverity.WARNING, path, null,
                "$unsafeBlankLinks link(s) com target=\"_blank\" sem rel=\"noopener noreferrer\".",
                "Adicione rel=\"noopener noreferrer\" para proteger a aba original.",
            )
        }
        val imgsWithoutAlt = IMG_TAG_REGEX.findAll(code).count { !it.value.contains("alt=", ignoreCase = true) }
        if (imgsWithoutAlt > 0) {
            findings += SentinelFinding(
                SentinelCategory.UX_ACCESSIBILITY, SentinelSeverity.WARNING, path, null,
                "$imgsWithoutAlt imagem(ns) HTML sem atributo alt para leitores de tela.",
                "Adicione texto alternativo descritivo (ou alt=\"\" se puramente decorativa).",
            )
        }
        val inputsWithoutLabel = INPUT_TAG_REGEX.findAll(code).count { tag ->
            val v = tag.value.lowercase()
            !v.contains("type=\"hidden\"") && !v.contains("aria-label=") &&
                !v.contains("placeholder=") && !v.contains("title=") && !code.contains("<label", ignoreCase = true)
        }
        if (inputsWithoutLabel > 0) {
            findings += SentinelFinding(
                SentinelCategory.UX_ACCESSIBILITY, SentinelSeverity.WARNING, path, null,
                "$inputsWithoutLabel campo(s) de entrada sem rótulo claro ou aria-label.",
                "Associe cada campo a um <label> ou aria-label descritivo.",
            )
        }
    }

    private fun scanComposeAccessibilityAndState(path: String, code: String, findings: MutableList<SentinelFinding>) {
        SMALL_ICON_BUTTON_SIZE_REGEX.findAll(code).forEach { m ->
            val dp = m.groupValues[1].toIntOrNull() ?: return@forEach
            if (dp < 48) {
                val lineNo = code.substring(0, m.range.first).count { it == '\n' } + 1
                findings += SentinelFinding(
                    SentinelCategory.UX_ACCESSIBILITY, SentinelSeverity.WARNING, path, lineNo,
                    "Botão de ícone com área de toque menor que 48dp (${dp}dp).",
                    "Mantenha o IconButton com pelo menos 48dp e redimensione apenas o Icon interno.",
                )
            }
        }
        val missingContentDesc = COMPOSE_ICON_IMAGE_CALL_REGEX.findAll(code).count { m ->
            val args = m.groupValues[1]
            !args.contains("contentDescription")
        }
        if (missingContentDesc > 0) {
            findings += SentinelFinding(
                SentinelCategory.UX_ACCESSIBILITY, SentinelSeverity.WARNING, path, null,
                "$missingContentDesc chamada(s) de Icon/Image sem parâmetro contentDescription.",
                "Adicione descrição clara para leitura de tela (ou null se puramente decorativa).",
            )
        }
        UNREMEMBERED_MUTABLE_STATE_REGEX.findAll(code).take(2).forEach { m ->
            val start = (m.range.first - 60).coerceAtLeast(0)
            val prefix = code.substring(start, m.range.first)
            if (!prefix.contains("remember")) {
                val lineNo = code.substring(0, m.range.first).count { it == '\n' } + 1
                findings += SentinelFinding(
                    SentinelCategory.LOGIC, SentinelSeverity.WARNING, path, lineNo,
                    "mutableStateOf() sem remember em arquivo Compose pode resetar o estado a cada recomposição.",
                    "Envolva com `remember { mutableStateOf(...) }` dentro de Composables ou mova para o ViewModel.",
                )
            }
        }
    }

    private fun detectCrossFileDuplication(files: List<ProjectFileEntity>): List<SentinelFinding> {
        val windowSize = 9
        val seen = mutableMapOf<String, MutableSet<String>>()
        val duplicates = mutableListOf<SentinelFinding>()
        for (f in files) {
            val lower = f.relativePath.lowercase()
            if (lower.endsWith(".xml") || lower.endsWith(".json") || lower.endsWith(".md") || lower.endsWith(".toml")) continue
            val normalizedLines = f.content.lineSequence()
                .map { it.trim() }
                .filter { line ->
                    line.length >= 14 &&
                        !line.startsWith("import ") &&
                        !line.startsWith("package ") &&
                        !line.startsWith("//") &&
                        !line.startsWith("/*") &&
                        !line.startsWith("*") &&
                        line != "} else {"
                }
                .toList()
            if (normalizedLines.size < windowSize) continue
            for (i in 0..(normalizedLines.size - windowSize)) {
                val chunk = normalizedLines.subList(i, i + windowSize).joinToString("\n")
                seen.getOrPut(chunk) { linkedSetOf() }.add(f.relativePath)
            }
        }
        seen.entries.filter { it.value.size >= 2 }.take(3).forEach { (_, paths) ->
            val list = paths.toList()
            duplicates += SentinelFinding(
                SentinelCategory.MAINTAINABILITY, SentinelSeverity.WARNING, list.first(), null,
                "Bloco de código repetido entre ${list.take(3).joinToString(", ")}.",
                "Considere extrair a lógica compartilhada para evitar manutenção duplicada.",
            )
        }
        return duplicates
    }

    private fun computeMaxBraceDepth(code: String): Int {
        var depth = 0
        var maxDepth = 0
        var inStr: Char? = null
        var inLine = false
        var inBlock = false
        var i = 0
        while (i < code.length) {
            val c = code[i]
            val next = if (i + 1 < code.length) code[i + 1] else '\u0000'
            when {
                inLine -> if (c == '\n') inLine = false
                inBlock -> if (c == '*' && next == '/') { inBlock = false; i++ }
                inStr != null -> {
                    if (c == '\\') i++
                    else if (c == inStr) inStr = null
                }
                c == '/' && next == '/' -> { inLine = true; i++ }
                c == '/' && next == '*' -> { inBlock = true; i++ }
                c == '"' || c == '`' -> inStr = c
                c == '{' -> { depth++; if (depth > maxDepth) maxDepth = depth }
                c == '}' -> if (depth > 0) depth--
            }
            i++
        }
        return maxDepth
    }

    /**
     * Lexer-aware brace balance helper so braces inside strings or comments never distort
     * function line-count measurements.
     */
    private fun findLongestFunctionLines(lines: List<String>): Pair<Int, Int>? {
        var bestStart = 0
        var bestLen = 0
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            if (FUNCTION_START_REGEX.containsMatchIn(line) && line.contains('{')) {
                var depth = 0
                var inStr: Char? = null
                var inBlock = false
                val start = i
                var j = i
                do {
                    val cur = lines[j]
                    var inLine = false
                    var k = 0
                    while (k < cur.length) {
                        val c = cur[k]
                        val next = if (k + 1 < cur.length) cur[k + 1] else '\u0000'
                        when {
                            inLine -> break
                            inBlock -> if (c == '*' && next == '/') { inBlock = false; k++ }
                            inStr != null -> {
                                if (c == '\\') k++
                                else if (c == inStr) inStr = null
                            }
                            c == '/' && next == '/' -> inLine = true
                            c == '/' && next == '*' -> { inBlock = true; k++ }
                            c == '"' || c == '`' -> inStr = c
                            c == '{' -> depth++
                            c == '}' -> depth--
                        }
                        k++
                    }
                    j++
                } while (j < lines.size && depth > 0)
                val len = j - start
                if (len > bestLen) { bestLen = len; bestStart = start + 1 }
                i = j
            } else i++
        }
        return if (bestLen > 0) bestStart to bestLen else null
    }

    private val KNOWN_SECRET_TOKEN_REGEX = Regex(
        """(?:AKIA[0-9A-Z]{16}|sk-[A-Za-z0-9_-]{24,}|AIza[0-9A-Za-z_-]{30,}|ghp_[A-Za-z0-9]{28,}|github_pat_[A-Za-z0-9_]{30,}|-----BEGIN (?:RSA |EC |OPENSSH )?PRIVATE KEY-----)"""
    )
    private val HARDCODED_JWT_REGEX = Regex(
        """eyJ[A-Za-z0-9_-]{10,}\.eyJ[A-Za-z0-9_-]{10,}\.[A-Za-z0-9_-]{10,}"""
    )
    private val HARDCODED_CREDENTIAL_REGEX = Regex(
        """(?i)\b(?:api[_-]?key|secret[_-]?key|client[_-]?secret|access[_-]?token|auth[_-]?token|password|passwd)\b\s*[:=]\s*["'][^"'\s]{10,}["']"""
    )
    private val SAFE_SECRET_EXCLUSION_REGEX = Regex(
        """(?i)(?:getenv|process\.env|BuildConfig|example|placeholder|changeme|your[_-]|sua[_-]|xxx|todo|mock|dummy|<[^>]+>|\$\{|env\[)"""
    )
    private val SQL_DYNAMIC_QUERY_REGEX = Regex(
        """(?i)(?:rawQuery|executeQuery|executeUpdate|sqlite3\.execute|cursor\.execute|db\.query|pool\.query|sequelize\.query|mysqli_query)\s*\(\s*(?:["'][^"']*(?:SELECT|INSERT|UPDATE|DELETE)[^"']*["']\s*\+|`[^`]*(?:SELECT|INSERT|UPDATE|DELETE)[^`]*\$\{|f["'][^"']*(?:SELECT|INSERT|UPDATE|DELETE)[^"']*\{)"""
    )
    private val SQL_INTERPOLATION_CALL_REGEX = Regex(
        """(?i)(?:String\.format\s*\(\s*["'][^"']*(?:SELECT|INSERT|UPDATE|DELETE)|["'](?:SELECT|INSERT|UPDATE|DELETE)\s+[^"']*\$\{?[A-Za-z_])"""
    )
    private val SQL_WRITE_STMT_REGEX = Regex("""(?i)\b(?:DELETE\s+FROM|UPDATE\s+\w+\s+SET)\b""")
    private val SQL_UNFILTERED_DELETE_UPDATE_REGEX = Regex("""(?i)(?:DELETE\s+FROM\s+[A-Za-z0-9_."]+|UPDATE\s+[A-Za-z0-9_."]+\s+SET\s+)[^;]*;""")
    private val CMD_EXEC_DYNAMIC_REGEX = Regex(
        """(?:Runtime\.getRuntime\(\)\.exec\(|child_process\.exec\(|execSync\(|os\.system\(|subprocess\.(?:run|Popen|call)\([^)]*shell\s*=\s*True)"""
    )
    private val PHP_EXEC_REGEX = Regex("""\b(?:shell_exec|passthru|proc_open)\s*\(""")
    private val UNSAFE_HTML_REGEX = Regex(
        """(?:\.innerHTML\s*=(?!=)|\.outerHTML\s*=(?!=)|document\.writeln?\s*\(|dangerouslySetInnerHTML\s*=|v-html\s*=|\[innerHTML\]\s*=)"""
    )
    private val STATIC_EMPTY_HTML_REGEX = Regex("""\.innerHTML\s*=\s*["']\s*["']""")
    private val REFLECTED_RESPONSE_XSS_REGEX = Regex(
        """res\.(?:send|write)\s*\([^;\n]*req\.(?:query|body|params)"""
    )
    private val UNSAFE_SERVER_FETCH_REGEX = Regex(
        """(?:fetch|axios\.(?:get|post|put|delete))\s*\(\s*req\.(?:query|body|params)"""
    )
    private val UNSAFE_JWT_DECODE_AUTH_REGEX = Regex(
        """(?i)(?:auth|verify|user|session|token).{0,40}jwt\.decode\(|jwt\.decode\(.{0,40}(?:auth|verify|user|session|token)"""
    )
    private val UNSAFE_REGEX_INPUT_REGEX = Regex(
        """new\s+RegExp\s*\(\s*(?:req\.(?:query|body|params)|userInput|searchQuery)"""
    )
    private val UNSAFE_EVAL_REGEX = Regex("""\b(?:eval\s*\(|new\s+Function\s*\()""")
    private val UNSAFE_URL_SCHEME_REGEX = Regex("""(?i)(?:href|src)\s*=\s*["']\s*(?:javascript:|vbscript:|data:text/html)""")
    private val INTERNAL_METADATA_REGEX = Regex("""(?:169\.254\.169\.254|metadata\.google\.internal)""")
    private val LOCAL_STORAGE_SECRET_REGEX = Regex(
        """(?i)localStorage\.setItem\(\s*["'][^"']*(?:token|jwt|session|password|secret|auth)[^"']*["']"""
    )
    private val DISABLED_TLS_REGEX = Regex(
        """(?i)(?:rejectUnauthorized\s*:\s*false|verify\s*=\s*False|InsecureSkipVerify\s*:\s*true|ALLOW_ALL_HOSTNAME_VERIFIER)"""
    )
    private val PATH_TRAVERSAL_LITERAL_REGEX = Regex(
        """(?:File\(|open\(|readFile(?:Sync)?\(|sendFile\()[^;\n]*(?:\.\./|req\.(?:params|query|body))"""
    )
    private val WILDCARD_POST_MESSAGE_REGEX = Regex("""postMessage\([^,\n]+,\s*["']\*["']\s*\)""")
    private val PROTOTYPE_POLLUTION_REGEX = Regex("""(?:__proto__|constructor\s*\[\s*["']prototype["']\s*\])""")
    private val INSECURE_RANDOM_FOR_SECRET_REGEX = Regex(
        """(?i)(?:token|otp|secret|password|salt|nonce|session[_-]?id|reset[_-]?code).*(?:Math\.random\(|Random\(\))|(?:Math\.random\(|Random\(\)).*(?:token|otp|secret|password|salt|nonce|session[_-]?id|reset[_-]?code)"""
    )
    private val PYTHON_UNSAFE_DESERIALIZE_REGEX = Regex("""(?:pickle\.loads?\(|yaml\.load\((?!.*SafeLoader))""")
    private val PYTHON_DEBUG_TRUE_REGEX = Regex("""^\s*DEBUG\s*=\s*True\b""")
    private val UNSAFE_C_FUNC_REGEX = Regex("""\b(?:gets|strcpy|strcat|sprintf)\s*\(""")
    private val WEAK_PASSWORD_HASH_REGEX = Regex(
        """(?i)(?:md5|sha1|sha-1)[^;\n]*(?:pass|senha|pwd)|(?:pass|senha|pwd)[^;\n]*(?:md5|sha1|sha-1)"""
    )
    private val PLAIN_PASSWORD_COMPARE_REGEX = Regex(
        """(?i)\b(?:password|senha)\b\s*(?:==|===)\s*[A-Za-z_][A-Za-z0-9_.]*"""
    )
    private val WILDCARD_CORS_CREDENTIALS_REGEX = Regex(
        """(?i)origin\s*:\s*["']\*["'][\s\S]{0,80}credentials\s*:\s*true|credentials\s*:\s*true[\s\S]{0,80}origin\s*:\s*["']\*["']"""
    )
    // Case-sensitive TODO/FIXME/UNIMPLEMENTED prevents matching the Portuguese word "todo" ("all/every")
    private val COMMENT_TODO_MARKER_REGEX = Regex(
        """(?://|#|/\*)\s*(?:TODO|FIXME|UNIMPLEMENTED)(?:\b|:)"""
    )
    private val COMMENT_OMISSION_MARKER_REGEX = Regex(
        """(?://|#|/\*)\s*(?:resto do c[oó]digo|rest of (?:the )?code|implement here|adicione aqui|existing code|seu c[oó]digo aqui)""",
        RegexOption.IGNORE_CASE,
    )
    private val CODE_STUB_MARKER_REGEX = Regex(
        """throw\s+NotImplementedError|\bTODO\s*\(|raise\s+NotImplementedError|\bFIXME\b|\bUNIMPLEMENTED\b"""
    )
    private val EMPTY_OR_COMMENT_CATCH_REGEX = Regex(
        """catch\s*(?:\([^)]*\))?\s*\{\s*(?://[^\n]*\n\s*|/\*[\s\S]{0,120}?\*/\s*)*}"""
    )
    private val PYTHON_BARE_EXCEPT_REGEX = Regex("""^\s*except\s*:\s*$""", RegexOption.MULTILINE)
    private val CATCH_GENERIC_EXCEPTION_REGEX = Regex("""catch\s*\([^)]*:\s*(?:Exception|Throwable)\s*\)""")
    private val ADD_EVENT_LISTENER_REGEX = Regex("""addEventListener\(""")
    private val REACT_EFFECT_NO_CLEANUP_REGEX = Regex("""useEffect\s*\([\s\S]{0,380}?(?:setInterval|addEventListener)\s*\([\s\S]{0,220}?\}\s*,\s*\[""")
    private val UNGUARDED_WHILE_TRUE_REGEX = Regex("""while\s*\(\s*true\s*\)\s*\{([^{}]{0,220})\}""")
    private val BROAD_STORAGE_PERM_REGEX = Regex("""(?:READ_EXTERNAL_STORAGE|WRITE_EXTERNAL_STORAGE|MANAGE_EXTERNAL_STORAGE)""")
    private val EXPORTED_SERVICE_RECEIVER_REGEX = Regex("""<(?:service|receiver)\b[\s\S]{0,420}?(?:/>|</(?:service|receiver)>)""", RegexOption.IGNORE_CASE)
    private val HTML_LANG_REGEX = Regex("""<html\b[^>]*\blang\s*=""", RegexOption.IGNORE_CASE)
    private val BLANK_TARGET_LINK_REGEX = Regex("""<a\b[^>]*target\s*=\s*["']_blank["'][^>]*>""", RegexOption.IGNORE_CASE)
    private val IMG_TAG_REGEX = Regex("""<img\b[^>]*>""", RegexOption.IGNORE_CASE)
    private val INPUT_TAG_REGEX = Regex("""<input\b[^>]*>""", RegexOption.IGNORE_CASE)
    private val SMALL_ICON_BUTTON_SIZE_REGEX = Regex(
        """IconButton\s*\([\s\S]{0,180}?\.size\(\s*(\d+)\.dp\s*\)"""
    )
    private val COMPOSE_ICON_IMAGE_CALL_REGEX = Regex("""\b(?:Icon|Image)\s*\(([^()]{1,240})\)""")
    private val UNREMEMBERED_MUTABLE_STATE_REGEX = Regex("""\b(?:var|val)\s+\w+\s+by\s+mutableStateOf\s*\(""")
    private val FUNCTION_START_REGEX = Regex(
        """^\s*(?:suspend\s+|private\s+|public\s+|internal\s+|override\s+|export\s+|async\s+)*(?:fun|function|def)\s+[A-Za-z_]"""
    )
}
