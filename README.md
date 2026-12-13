# OpenJarvis Mobile

Aplicativo Android nativo em Kotlin + Jetpack Compose para conversar com:

- servidor próprio do OpenJarvis por WebSocket;
- Google Gemini;
- OpenAI;
- APIs compatíveis com o formato `/chat/completions`.

O projeto original foi localizado em [open-jarvis/OpenJarvis](https://github.com/open-jarvis/OpenJarvis). O código está sob Apache-2.0 e seu README identifica Stanford Hazy Research/Scaling Intelligence Lab como mantenedores. O ZIP Android fornecido não continha esse código-fonte; portanto, esta aplicação não afirma portar ou embutir o motor. Ela pode conectar a um servidor original OpenJarvis pelo endpoint `/v1/chat/stream`.

### O que foi verificado no motor original

- `src/openjarvis/agents` implementa agentes, incluindo `simple`, `orchestrator`, `native_react`, `deep_research`, `operative` e agentes agendados/contínuos.
- `src/openjarvis/engine` implementa adaptadores de modelos locais e cloud; `pyproject.toml` define Python `>=3.11,<3.14` e extensões opcionais para engines e ferramentas.
- `src/openjarvis/memory` e `src/openjarvis/tools/storage` contêm memória e armazenamento; o backend SQLite pode depender da extensão nativa Rust `openjarvis_rust`.
- `src/openjarvis/tools` contém ferramentas, incluindo pesquisa, recuperação, memória, agentes, arquivos e shell. O servidor aplica controles próprios de segurança/capacidade.
- `src/openjarvis/server/api_routes.py` fornece rotas REST para agentes e memória e WebSocket `/v1/chat/stream`. A implementação consultada recebe `message`, `model` e `agent`, mas o handler de WebSocket cria uma mensagem apenas com o texto atual e envia direto ao engine. Ele não despacha `agent`, não injeta automaticamente memória/ferramentas e não aceita o histórico inteiro nesse handler.

Consequentemente, histórico e contexto multi-turn são enviados pelos provedores Gemini/OpenAI/OpenAI-compatible e salvos localmente. No modo servidor OpenJarvis, o app envia cada turno individual ao endpoint original; a integração Android ainda não chama diretamente as APIs REST de agentes/memória. Esses recursos não são anunciados como integrados no app.

## Funcionalidades

- chat nativo;
- Gemini como provedor inicial, sem exigir servidor local;
- respostas incrementais em streaming e cancelamento da geração;
- histórico persistente limitado a 25 conversas e 50 mensagens por conversa;
- provedores intercambiáveis;
- API keys protegidas pelo Android Keystore;
- configuração persistida localmente;
- indicador visual de conexão;
- confirmação para apagar histórico;
- validação de URL, tamanho de mensagem e campos obrigatórios;
- logs de exceções via Android Log;
- sem execução de comandos ou acesso root.

## Arquitetura

`Compose -> MainActivity -> OpenJarvisApi -> OkHttp -> provedor selecionado`

`ChatRepository` persiste o histórico em SharedPreferences como JSON. `SecurePreferences` cifra API keys com AES-GCM usando uma chave não exportável do AndroidKeyStore.

## Requisitos

- Android 8.0 (API 26) ou superior;
- recomendação Android 11+ para o alvo do projeto;
- JDK 17;
- Android SDK 35;
- Gradle 8.9.

## Instalação local

1. Abra `OpenJarvis-Android` no Android Studio.
2. Permita o sincronismo Gradle.
3. Selecione um aparelho ou emulador API 26+.
4. Execute o módulo `app`.

Pelo terminal:

```sh
./gradlew assembleDebug
```

## Configuração

Abra **Config** no aplicativo.

Em uma instalação nova, o app seleciona Gemini e não tenta conectar a `127.0.0.1`. Configure a API Key nas configurações; ela é usada diretamente nas chamadas HTTPS e fica criptografada com Android Keystore. O indicador só muda para **Conectado** após receber conteúdo do provedor. Erros HTTP, falhas de rede e respostas vazias são apresentados como falhas, sem resposta simulada. O botão **Parar** cancela a geração em andamento.

Na configuração Gemini, **Obter chave no Google AI Studio** abre a página oficial para criar a chave. Volte ao app, cole a chave em **Chave da API Gemini** e toque em **Salvar configuração**. Não há chave padrão no app. Para habilitar o teste real do Actions, adicione a mesma chave como `GEMINI_API_KEY` em **Settings → Secrets and variables → Actions** no repositório.

### Servidor OpenJarvis

- URL base: `https://servidor.exemplo` ou `http://IP_LOCAL:8000`;
- modelo: nome aceito pelo servidor;
- API Key: opcional, enviada como `Authorization: Bearer ...`;
- contrato: WebSocket `${URL}/v1/chat/stream`.

HTTP cleartext está habilitado apenas na variante Debug para desenvolvimento em rede confiável. Release exige HTTPS/WSS.

### Gemini

- URL base: `https://generativelanguage.googleapis.com/v1beta`;
- modelo padrão: `gemini-2.5-flash`;
- API Key obrigatória.

### OpenAI

- URL base: `https://api.openai.com/v1`;
- modelo: por exemplo `gpt-4o-mini`;
- API Key obrigatória.

### API compatível

Use uma URL base terminada em `/v1` ou em `/chat/completions`. O app envia JSON no formato OpenAI.

## Segurança

- a API key não aparece no APK como constante;
- a chave AES fica no Android Keystore;
- a credencial é salva sincronamente no SharedPreferences criptografado e relida pelo mesmo nome de preferência antes do envio;
- falhas de descriptografia são exibidas sem apagar automaticamente o valor armazenado;
- histórico não contém credenciais;
- backup de dados do aplicativo está desativado;
- entradas são limitadas;
- ferramentas do motor devem continuar autorizadas pelo servidor; o Android não executa comandos arbitrários.

## GitHub Actions

O workflow `.github/workflows/android.yml` executa testes e gera o APK Debug. Para solicitar o teste de smoke contra a API Gemini real, configure o secret `GEMINI_API_KEY` e dispare `workflow_dispatch` com `run_gemini_smoke_test=true`; o secret não é disponibilizado em execuções de pull request. Sem essa opção, o teste real é ignorado e os testes locais continuam sendo executados.
Usa JDK 17, Gradle Wrapper 8.9, AGP 8.7.3, Kotlin 2.0.21, Google Maven, Maven Central e SDK/API 35. O cache Gradle é habilitado e falhas de rede reconhecidas são tentadas novamente até três vezes; falhas de compilação ou outras causas param sem ocultar o log.

Para gerar Release assinado, configure estes GitHub Secrets:

- `ANDROID_KEYSTORE_BASE64`
- `ANDROID_KEYSTORE_PASSWORD`
- `ANDROID_KEY_ALIAS`
- `ANDROID_KEY_PASSWORD`

`ANDROID_KEYSTORE_BASE64` deve conter o `.jks` em Base64:

```sh
base64 -w0 release.jks
```

Os APKs ficam disponíveis como artifacts `OpenJarvis-Mobile-debug` e `OpenJarvis-Mobile-release`.

## Limitações conhecidas

- não há pacote local do motor OpenJarvis nesta base; o Python/Rust original exige runtime e dependências próprios e não é um runtime Android;
- provedores cloud exigem conexão de rede;
- o motor deve executar em servidor ou runtime compatível separado;
- em modo OpenJarvis server, o endpoint WebSocket atual da upstream atende cada mensagem individualmente, sem envio do histórico multi-turn;
- histórico usa JSON local e não é sincronizado entre dispositivos;
- não há upload de arquivos, voz ou configuração direta de agentes/memória da API upstream nesta integração;
- não há modo offline funcional de IA.
