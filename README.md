# OmniCria 2

OmniCria 2 é uma reconstrução independente do aplicativo Android. O código da versão anterior não faz parte do novo módulo.

## O que já existe nesta base

- Aplicativo Android nativo com Jetpack Compose.
- Interface de chat com histórico local.
- Adaptadores para endpoints compatíveis com OpenAI Chat Completions e Anthropic Messages.
- Credenciais do provedor protegidas pelo Android Keystore.
- Agente com planejamento, geração, revisão independente e uma rodada de correção.
- Memórias manuais locais.
- Armazenamento de projetos gerados e exportação ZIP.
- Seleção de anexos por Storage Access Framework, com limite local de 512 MB por arquivo. Arquivos binários e grandes permanecem locais; a versão atual envia ao modelo somente prévias textuais pequenas.

## Build

Abra a pasta `android/` no Android Studio ou execute:

```bash
cd android
./gradlew assembleDebug testDebugUnitTest
```

O APK de depuração será gerado em `android/app/build/outputs/apk/debug/app-debug.apk`.

## Configuração do modelo

Em Configurações, escolha o protocolo, informe a URL do provedor e o nome exato do modelo. A chave é opcional para serviços locais sem autenticação e, quando preenchida, é criptografada no Android Keystore. O aplicativo não inclui uma chave de API compartilhada.

## API REST própria

O aplicativo inclui um servidor REST integrado, sem depender de um gateway de API externo:

- `GET /v1/health`: estado do servidor, sem autenticação.
- `GET /v1/models`: modelo configurado, com Bearer token.
- `POST /v1/generate`: gera uma resposta ou arquivos de projeto, com Bearer token.
- `POST /v1/chat/completions`: formato básico compatível com clientes OpenAI, com Bearer token.
- `GET /docs` e `GET /openapi.json`: documentação e especificação.

A porta padrão é 8765 e o servidor fica limitado a `127.0.0.1` por padrão. A opção de rede local precisa ser ativada manualmente. Crie uma chave `oc_live_` na aba API. O aplicativo guarda somente o hash SHA-256 da chave e mostra o segredo completo uma única vez.

Exemplo:

```bash
curl -X POST http://127.0.0.1:8765/v1/generate \
  -H "Authorization: Bearer oc_live_SUA_CHAVE" \
  -H "Content-Type: application/json" \
  -d '{"prompt":"Crie um aplicativo de tarefas"}'
```

O servidor funciona enquanto o processo principal do OmniCria está ativo. Ele não é um serviço de nuvem nem publica o aparelho na internet. Acesso LAN usa HTTP sem TLS e deve ser usado somente em redes confiáveis, com chave privada.

## Limites importantes

A revisão da IA é uma revisão feita pelo modelo, não uma compilação ou execução real do projeto criado. A validação de build, execução de testes reais, geração de imagens e capacidades multimodais adicionais serão adicionadas como módulos independentes, sem reintroduzir o runtime antigo.
