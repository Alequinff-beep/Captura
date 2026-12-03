# Captura — inspetor de requisições do Chrome para Android

App no estilo HttpCanary / Reqable. Ele captura as requisições HTTP e HTTPS que o **Chrome** faz no próprio celular, sem root.
Para cada requisição você vê:

- método, URL, status, duração e tamanho
- **todos os cabeçalhos** da requisição e da resposta, na ordem original
- **cookies enviados** (`Cookie`) e **recebidos** (`Set-Cookie`, com Domain, Path, Expires, HttpOnly, Secure e SameSite)
- corpo da requisição e da resposta: JSON formatado, texto, imagens e hex para binários (gzip/deflate descompactados)
- parâmetros da URL, dados de TLS do servidor e handshake de WebSocket
- copiar como **cURL**, compartilhar tudo em texto e **exportar HAR** (abre no Chrome DevTools, Charles ou Reqable)
- geração do **certificado CA** e atalho para instalá-lo nas Configurações do Android

### Novidades da versão 1.1
- **Repetir requisição** com um toque e **Editar e reenviar**: muda o método, a URL, os headers, os cookies e o corpo. Também dá para criar uma **requisição nova** do zero (botão +).
- **Filtros por tipo** (API/JSON, Documento, Script, CSS, Imagem, Mídia, Erros), com contador em cada um.
- **Busca** em URL, status, headers e cookies. Por exemplo, procure o nome de um cookie ou um token.
- **Regras de hosts**:
  - **Bloquear:** o app responde 403 e nada chega ao servidor.
  - **Não descriptografar:** o HTTPS passa direto, sem ser lido.
- **Pausar gravação:** o Chrome continua funcionando, mas nada novo entra na lista.
- **Estatísticas:** total baixado e enviado, tempo médio, status, tipos e hosts mais acessados. Tocar em um host filtra a lista.
- **Copiar como** cURL, fetch (JavaScript), Python (requests), requisição/resposta HTTP bruta ou só o corpo.
- O HAR exporta só a lista filtrada, e o app pede confirmação antes de limpar a lista.

> Use somente no seu próprio aparelho e em tráfego que você tem direito de inspecionar.

## Como funciona

```
Chrome ──(proxy HTTP definido pela VPN local)──▶ Proxy 127.0.0.1:8899 (no app)
                                                  │  CONNECT → TLS com certificado gerado pela CA do app
                                                  │  lê/registra headers, cookies e corpos
                                                  └──▶ OkHttp ──▶ servidor real
```

- O app abre uma **VPN local** (`VpnService`). Nada sai do celular por ela. A VPN só serve para aplicar `setHttpProxy(127.0.0.1:8899)`, e por padrão ela vale só para o Chrome.
- Como o Chrome passa a usar um proxy HTTP, ele **desliga o QUIC/HTTP3** sozinho. Por isso tudo chega via TCP e pode ser lido.
- Para o HTTPS, o app cria uma CA própria (BouncyCastle) e emite na hora um certificado para cada domínio. O Chrome no Android confia em CAs instaladas pelo usuário, então funciona sem root.

## Como gerar o APK

### Opção A: pelo celular, sem computador (GitHub Actions)
1. Crie um repositório no GitHub (pode ser privado) e envie esta pasta inteira.
2. Abra a aba **Actions**. O workflow **"Gerar APK"** roda sozinho a cada envio.
3. Quando terminar, abra a execução e baixe o artefato **Captura-apk**. Ele é um .zip com o `app-debug.apk` dentro.
4. Instale o APK. O Android vai pedir para permitir "instalar apps desconhecidos".

### Opção B: Android Studio
1. Abra a pasta `Captura` no Android Studio (Koala ou mais novo) e espere o Gradle sincronizar.
2. Use **Run ▶** com o celular conectado, ou **Build → Build APK(s)**.

Requisitos: Android 10 ou superior.

## Primeiro uso

1. Abra o app e toque em **Salvar certificado**. Ele grava `Captura_CA.crt` em Downloads.
2. Toque em **Abrir Configurações** e instale o arquivo como **Certificado de CA**:
   - Pixel/Android puro: Segurança e privacidade → Mais configurações de segurança → Criptografia e credenciais → Instalar um certificado → Certificado de CA
   - Samsung: Biometria e segurança → Outras configurações de segurança → Instalar do armazenamento do dispositivo → Certificado CA
   - Em outros aparelhos: pesquise "certificado CA" nas Configurações.
3. Volte ao app. O cartão fica verde com "Certificado CA instalado".
4. Toque em **Iniciar captura** e aceite o pedido de VPN.
5. **Feche o Chrome por completo e abra de novo**. Depois disso, as requisições aparecem na lista.

## Limitações conhecidas

- O app troca o `Accept-Encoding` do Chrome (`br, zstd`) por `gzip, deflate` para conseguir mostrar o corpo. Na tela, o header aparece como o Chrome enviou.
- A conexão entre o Chrome e o app usa HTTP/1.1. Entre o app e o servidor real pode ser HTTP/2.
- WebSocket: o handshake (headers e cookies) é registrado e os frames são repassados, mas não são decodificados.
- Os corpos são guardados até 8 MB por requisição e a lista mantém as últimas 3000 requisições, tudo só na memória.
- Se você ligar "todos os apps", os apps que não confiam em CAs do usuário vão falhar no HTTPS enquanto a captura estiver ativa.
- Breakpoints (pausar uma requisição ao vivo para editar) ainda não existem.

## Estrutura

```
app/src/main/java/com/captura/app/
  cert/CertManager.kt        CA + certificados por domínio + verificação de instalação
  proxy/ProxyServer.kt       proxy MITM (HTTP/HTTPS/WebSocket) + encaminhamento via OkHttp
  proxy/HttpIO.kt            leitura de HTTP/1.1 (headers, chunked, 100-continue)
  vpn/CaptureVpnService.kt   VPN local que aplica o proxy só no Chrome
  data/TrafficStore.kt       modelo e lista em memória
  data/Bodies.kt             descompressão, JSON, hex, parser de cookies
  data/Exporters.kt          cURL, texto, HAR, salvar em Downloads
  ui/                        telas Compose (lista e detalhe com abas)
```
