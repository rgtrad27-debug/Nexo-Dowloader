# NEXO Download Android 2.0 — projeto-fonte

Projeto Android nativo em Kotlin, desenvolvido com base na extensão Mister Download Manager 0.6.0 enviada pelo usuário e no conceito do instalador Mister Download Manager 0.5.2.

## O que foi implementado nesta etapa

### Navegador e detecção
- Navegador interno Android WebView.
- Recebimento de links compartilhados por outros aplicativos.
- Captura de downloads diretos sinalizados pelo WebView.
- Varredura do DOM: elementos `video`, `audio`, `source`, links de arquivos e imagens.
- Varredura complementar de recursos expostos por `performance.getEntriesByType('resource')`.
- Identificação separada de manifests HLS (`.m3u8`) e DASH (`.mpd`), sem fingir que são arquivos finais.
- Encaminhamento de cookies, User-Agent e Referer disponíveis na sessão para downloads HTTP(S).

### Motor de downloads
- Serviço Android em primeiro plano com notificação persistente.
- Fila serial de transferências HTTP(S), com histórico persistido.
- Download em blocos e gravação incremental.
- Retomada por `Range: bytes=...` quando o servidor responde com HTTP 206.
- Reinício seguro quando o servidor ignora Range e responde HTTP 200.
- Pausar, retomar, cancelar e tentar novamente.
- Verificação de erros HTTP, timeout e gravação final do arquivo.
- Recuperação de tarefas interrompidas após recriação do processo.
- Arquivos concluídos podem ser abertos por outros aplicativos via FileProvider.
- Arquivos guardados na pasta privada externa do aplicativo: `Android/data/com.nexodownload.mobile/files/Download/NEXO`.

## Referência funcional analisada

A extensão Mister Download Manager 0.6.0 no ZIP tem Manifest V3, scripts `background.js`, `page.js` e `video.js`, permissões de downloads, cookies, webRequest, scripting, declarativeNetRequest, proxy e nativeMessaging. O código de vídeo encaminha solicitações de qualidade para um host nativo chamado `com.misterdownloadmanager.host`; o próprio comentário do código identifica a integração com o aplicativo desktop. Portanto, a extensão não contém sozinha todo o motor de extração de vídeo.

O instalador EXE 0.5.2 é um executável PE Windows; não é fonte Android nem pode ser convertido diretamente em APK.

## Limitações deliberadas

- Não existe compatibilidade universal com todos os sites. A página pode ocultar URLs, usar URLs `blob:`, exigir tokens efêmeros, autenticação especial ou bloquear o WebView.
- A retomada só funciona quando o servidor oferece suporte HTTP Range. O código reinicia o download quando o servidor não aceita a faixa solicitada.
- O detector identifica manifests HLS/DASH, mas esta versão ainda não tem empacotador/gerenciador offline Media3 para consolidar segmentos em um MP4 reproduzível.
- Não inclui yt-dlp nem reproduz o Native Messaging do desktop. A extração por site e a seleção de qualidades de vídeos exigem uma integração Android própria que ainda precisa ser adicionada e testada.
- DRM, paywalls, autenticação, controles anti-bot e restrições de acesso não são contornados.
- Tráfego HTTP sem TLS é permitido para compatibilidade, mas é inseguro; cookies só são enviados em HTTPS.
- Downloads usam diretório externo privado do app; não aparecem automaticamente na pasta pública Downloads. A etapa de exportação via Storage Access Framework/MediaStore ainda precisa ser feita.
- Fila atual é serial (um download ativo de cada vez), não paralela.

## Ambiente de compilação

- Android Studio recente.
- JDK 17 ou 21.
- Android SDK Platform 35.
- Gradle 8.9 ou versão compatível com Android Gradle Plugin 8.7.3.

Abra esta pasta no Android Studio e aguarde a sincronização do Gradle. Para APK: **Build > Build Bundle(s) / APK(s) > Build APK(s)**.

## Estado de validação desta entrega

O ambiente de execução usado para preparar este pacote tem JDK 21, mas não possui Gradle, Android SDK nem acesso DNS à internet para baixar esses componentes. Assim, foi possível revisar os arquivos e a estrutura, mas não executar `assembleDebug`, testes instrumentados nem instalar em um aparelho neste ambiente. Não declarar esta versão como APK compilado ou testado em dispositivo.

## Próximas etapas técnicas

1. Configurar Gradle Wrapper e compilar em ambiente Android Studio/SDK.
2. Corrigir eventuais erros de compilação que só aparecem com Android SDK/AGP.
3. Adicionar Media3 DownloadService/Cache para downloads offline de HLS/DASH não protegidos, respeitando licenças e restrições do provedor.
4. Adicionar exportação para Downloads público via MediaStore/Storage Access Framework.
5. Criar filtros, pesquisa, ordenação, configurações por site, detecção de nomes/tipos via HEAD e fila concorrente configurável.
6. Testar em sites de amostra com arquivos diretos autorizados e em aparelho Android físico.
