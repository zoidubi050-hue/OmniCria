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

## Limites importantes

A revisão da IA é uma revisão feita pelo modelo, não uma compilação ou execução real do projeto criado. A validação de build, execução de testes reais, geração de imagens e capacidades multimodais adicionais serão adicionadas como módulos independentes, sem reintroduzir o runtime antigo.
