# Spec visual — X Pro Cordova v41 (molde de fidelidade para a v2.1 Kotlin/Compose)

Fonte única: `~/workspace/your_files/Will Player TV - Corrigido/index.html` (1.316.377 bytes, arquivo único; CSS em 1 bloco `<style>` de 195.746 chars + camadas de overrides v39–v41 no fim do bloco — em conflito, vale a ÚLTIMA regra do arquivo). Extraído por leitura de código em 2026-12-10. Textos literais em pt-BR copiados do HTML / dicionário i18n `pt`.

> ⚠️ Arquitetura do CSS: o arquivo acumula camadas (base → v20 → v39/v40/v41). Vários valores aparecem 2–4× com valores diferentes; esta spec registra o valor EFETIVO (último no cascade) e, quando útil, o valor base. Geometria de `.login-wrap`, `.home-3d`, `#vbox`/`#vboxVod` é a medida na v40 e mantida na v41 (comentário explícito no código).

---

## 0. Identidade global

### 0.1 Variáveis `:root` / tema padrão `will` (= X Pro)

| Token | Hex | Uso |
|---|---|---|
| `--bg` | `#07070b` | Fundo geral do app (`body`) |
| `--pn` | `#12121a` | Painel (coluna direita Ao Vivo, caixa de Configurações) |
| `--cd` | `#1a1a25` | Cartão/painel padrão (`.panel`, `.item-btn`) |
| `--rd` | `#e50914` | **Destaque primário** (vermelho X Pro/Netflix) |
| `--rd2` | `#b80610` | Base do gradiente do botão vermelho |
| `--glow` | `#24080c` | Brilho/fundo avermelhado |
| `--tx` | `#ffffff` | Texto primário |
| `--mt` | `#a1a1aa` | Texto secundário/apagado |
| `--bd` | `#2a2a3b` | Bordas e divisórias |
| `--gd` | `#f5c518` | Dourado (favorito ativo, horários EPG `#fbbf24` é o tom usado nas células) |
| `--ok` | `#22c55e` | Sucesso/online |

### 0.2 Cores literais recorrentes (fora das variáveis)

- Fundo de colunas laterais: `#0b0b10`; barras (nav/search/header): `#0e0e15`.
- Cartão de categoria/poster: `#181822` com borda `#2e2e3d` / `#2d2d3c`.
- Campo de texto: fundo `#0d0d13`, borda `#353548` (base); em PIN usa `var(--cd)`/`var(--bd)`.
- Texto terciário: `#71717a`; texto claro secundário: `#e4e4e7`, `#d4d4d8`.
- Vermelho vivo (logo, gradientes, foco): `#ff1e29`; escurecimentos: `#8f060d`, `#7a060d`, `#c40710`, `#590207` (sombra do botão vermelho).
- Item tocando (Ao Vivo): fundo `#291218`, borda `var(--rd)`; item selecionado: fundo `#262634`, borda `#fff`.
- EPG "agora": fundo `#2a1215`, borda `#e50914`; horário em `#fbbf24`.
- Status login: ok `#0f1d15`/`#86efac`; erro `#1e180c`/`#fde047` (amarelo, não vermelho); loading `#1d1014`.

### 0.3 Temas alternativos (Configurações → Tema) — trocar só as variáveis

| Tema | `--bg` | `--pn` | `--cd` | `--rd` | `--rd2` | `--glow` |
|---|---|---|---|---|---|---|
| X Pro (`will`) | `#07070b` | `#12121a` | `#1a1a25` | `#e50914` | `#b80610` | `#24080c` |
| Netflix | `#000000` | `#141414` | `#1f1f1f` | `#e50914` | `#b00610` | `#2b060a` |
| Prime Video | `#0f171e` | `#1a242e` | `#22303c` | `#00a8e1` | `#0077a3` | `#06222e` |
| Disney+ | `#040714` | `#0a1628` | `#12233d` | `#0063e5` | `#0a2a6b` | `#0a1030` |
| Verde | `#04120c` | `#0b1f16` | `#10291e` | `#10b981` | `#047857` | `#052e1d` |

### 0.4 Tipografia

- Família única: `Arial, Helvetica, sans-serif` (monospace só em diagnóstico: `ui-monospace, Menlo, Consolas, monospace`).
- Pesos: 700 (botões secundários/links), 800 (botões, categorias, títulos de cartão), 900 (títulos, logo, hero).
- Tamanhos-base: corpo/cartões `.72–.82rem`; título de painel `.92rem` 900; sinopse `.74rem`; microtextos `.58–.68rem`.
- Foco de TV (todos os elementos focáveis): `outline: 3px solid #e50914; outline-offset: 2px`.

### 0.5 Componentes base

- **`.btn`** — gradiente `linear-gradient(180deg,#2b2b3a,#1c1c27)`, texto `#fff`, borda `1px solid #3c3c50`, **raio 8px**, padding `8px 11px` (hero: `9px 16px`), fonte `.75rem` 800, sombra `0 3px 0 #0c0c11`, `white-space:nowrap`.
  - `.btn.red` — gradiente `linear-gradient(180deg,#f6121d,#c40710)` (camada final; base: `var(--rd)→var(--rd2)`), borda `var(--rd)`, sombra `0 6px 18px rgba(229,9,20,.35)` + inset branco.
  - `.btn.wht` — gradiente `#ffffff→#dcdce2`, texto `#000` (é o "▶ Assistir" do detalhe e do hero).
  - `.btn.fav` — borda e texto `var(--gd)` quando favorito.
- **`.panel`** — fundo `var(--cd)`, borda `1px solid var(--bd)`, **raio 8px**, padding `10px`, coluna com gap `8px`.
- **`.bdg`** (badge) — `.6rem` 800, padding `2px 6px`, raio `4px`, fundo `#272736`; `.red` = `var(--rd)`; `.grn` = `rgba(34,197,94,.2)`/texto `#4ade80`.
- **Campo (`input,textarea`)** — largura 100%, fundo `#0d0d13`, borda `1px solid #353548`, raio `8px`, padding `8px 10px`, fonte `.82rem`; foco: outline `3px solid #fff` + `box-shadow 0 0 0 5px rgba(229,9,20,.85)` + borda `var(--rd)`. Nos formulários de login: fonte `1rem`, padding `12px 14px`.
- **Cabeçalho global (`header`, sempre visível)** — esquerda: ícone SVG 40×40 (quadrado raio 12, gradiente `#ff1e29→#8f060d`, triângulo play branco + "X PRO") + título `X PRO` (o "PRO" em destaque) e subtítulo `@williannn0921`; direita: `↔ Horizontal` (só celular), `⛶ Tela Cheia` (oculto por padrão), `⚙️ Lista` (`#bCfg`, volta à entrada), `⚙️` (`#bSettings`, abre Configurações).
- **Marca `X PRO`** — `.brand-mark-3d`: `1.45rem` 900, `X` em `#ff1e29`/`var(--rd)` (`.l-red`), `PRO` branco (`.w-white`), sombra 3D empilhada (`#7a060d/#c40710/#8f060d/#5c0409` + glow `rgba(229,9,20,.35)`). Ícone do login: imagem 84×84, raio 22px.
- **Rodapé da entrada** — logo `X PRO` (`1.6rem`) + `Insta: @williannn0921`; cantos fixos no app: badges `Insta: @williannn0921` e Pix (canto inferior, `.corner-3d-bar`).

---

## 1. Entrada — Login, Boas-vindas, Perfis/Contas salvas, QR, Vendedor, Stalker

Contêiner: `#cfg` → `.login-wrap` (coluna, gap 14px; base `max-width:430px`, padding `26px 16px 20px`; em telas ≥1100px `#cfg{max-width:1120px; padding:24px 28px 80px}`). Fundo cinematográfico opcional `#cineBackdrop`: 2 camadas fixas de backdrops TMDB com crossfade 1,2s, troca ~10s, `display:none` se TMDB falhar (login nunca espera por ele).

Ordem visual da `.login-wrap`:

1. **Marca** (`.login-brand`, centrada): ícone 84×84 raio 22 + `X PRO` (`1.7rem`) + subtítulo `Filmes, séries e canais ao vivo` (`.78rem`, `#a1a1aa`).
2. Uma das sub-telas abaixo (só uma visível por vez).
3. Rodapé: logo + `Insta: @williannn0921` (`.72rem`, `#71717a`/`#a1a1aa`); botões de fornecedor/Instagram (`#bSupplier`, `#bInstaPromo`, painéis de contato ocultos).

### 1.1 Boas-vindas (conta salva, sem auto-login) — `#welcomeView`

- Logo `X PRO` grande (`.welcome-logo`).
- Título: `SEJA BEM-VINDO DE VOLTA` (900, com sombra/glow vermelho).
- Subtítulo literal: `Filmes, séries e canais ao vivo em um só lugar. Toque em entrar para continuar.`
- Botão primário (vermelho, largo): `ENTRAR AGORA` (`#bWelcomeEnter`).
- Link/botão secundário: `Usar outra lista` (`#bWelcomeOther`).
- Regra: abrir com login salvo NÃO conecta; só mostra esta tela/perfil até tocar em Entrar (exceção: ativação por QR entra sozinha).

### 1.2 Seletor de perfis "Quem está assistindo?" — `#pickerView`

- Fundo decorativo 3D gigante `X PRO` (`.picker-bg3d`, atrás, sem interação).
- Título: `Quem está assistindo?` (`1.25rem` 900, sombra + glow vermelho).
- `.picker-grid`: fileira horizontal rolável (gap 12px) de `.picker-card` — cada cartão: **128px fixos de largura**, fundo gradiente `linear-gradient(165deg,#262636,#17171f 60%,#101016)`, borda `1px solid #3d3d55`, **raio 16px**, padding `14px 6px`, coluna centrada gap 8px; bola-avatar 64×64 (ver §1.3) com inicial; nome `.8rem` 800 centrado; no modo gerenciar, selo de exclusão `.picker-del` (`.62rem`, `#f87171`, 800).
  - Cartão selecionado (`.sel`): borda `var(--rd)` + `box-shadow 0 0 0 1px var(--rd)` + glow `rgba(229,9,20,.35)`.
  - Hover/foco: sobe −4px, escala 1.03, borda `#6b6b8a`.
  - Cartão "adicionar": círculo 64×64 com borda tracejada `2px dashed #52525b`, `+` `1.6rem` em `#a1a1aa`.
- Botões abaixo: `Gerenciar perfis` (`#bManageProfiles`) e `← Voltar` (`#bPickerBack`), estilo `.login-switch`.

### 1.3 Conta salva (perfil único/carrossel) — `#savedProfile`

Cartão `.login-profile`: gradiente final `linear-gradient(165deg,#232332,#14141d 55%,#0d0d13)`, borda `1px solid #3d3d55`, **raio 14px**, padding `20px 14px`, coluna centrada gap 10px, sombras profundas + filete `rgba(229,9,20,.06)`.

- Carrossel de contas (`.acc-carousel-wrap`): setas circulares `‹`/`›` (34×34, fundo `#14141d`, borda `#3a3a4e`, texto `#e4e4e7`) + faixa rolável com snap; cada conta = bola 46×46 (no seletor, 64×64) + nome embaixo (`.62rem`, `#a1a1aa`, máx. 56px, reticências).
  - **Bola-avatar (`.acc-ball`)**: círculo, inicial em branco 900 (`1.15rem`; 64px→`1.5rem`), fundo `radial-gradient(circle at 32% 28%, #ff6b73, #e50914 55%, #7a060d 85%)`; selecionada: escala 1.18 + borda `2px solid #fff`.
- Avatar grande (`.login-avatar`): 72×72 círculo, mesmo radial vermelho (`#ff6b73 → #e50914 45% → #7a060d`), inicial `2rem` 900.
- Bloco "quem": nome em negrito `1.05rem`; usuário e servidor em `.75rem` `#a1a1aa` (quebra em qualquer ponto).
- Botão primário vermelho largo (`.login-enter`: 100%, `1.05rem`, padding 13px): `▶ Entrar` (`#bEnterSaved`).
- Secundários: `✏️ Editar nome` (`#bEditName`), `＋ Adicionar conta` (`#bSwitchAccount`).
- Edição de nome (oculta): campo placeholder `Nome da conta (ex.: Filho)` (máx. 20 chars) + `Salvar nome` + `Cancelar`.

### 1.4 Formulário Xtream — `#loginForm > #f-xt` (cartão `.box-3d.active`)

- Título do cartão: `Entrar com sua lista` (`1.05rem` 900, centrado).
- Campos empilhados (`.login-field`, rótulo `.75rem` acima do campo), NESTA ordem:
  1. `Usuário` — placeholder `Digite o usuário` (`#iU`, autocomplete username)
  2. `Senha` — placeholder `Digite a senha` (`#iP`, password)
  3. `Servidor (lista)` — placeholder `ex.: struos.online` (`#iH`, url; host curto basta, o app completa https)
- Servidores recentes (`#recentServers`, oculto se vazio): chips pill (raio 999px, fundo `#14141d`, borda `#2e2e3e`, texto `#e4e4e7`, `.78rem`, padding `6px 12px`).
- Botão primário vermelho largo: `▶ Entrar` (`#lXt`).
- Caixa de status (`#loginStatusBox`, §0.2): bolinha + texto (ex.: `Conectando, aguarde...`).

### 1.5 Formulário M3U — `#f-ur` (alternativo, via `Usar lista M3U`)

1. `Link da Lista M3U` — placeholder `Cole o link M3U, M3U8 ou get.php...` (`#iUrl`) + botão vermelho `▶ Carregar Link M3U`.
2. Caixa de status própria (`#m3uStatusBox`): `Conectando, aguarde...`.
3. `Colar Lista M3U` — textarea placeholder `Cole o texto da lista (#EXTM3U...)` + botão `▶ Processar Texto`.
4. `Arquivo M3U / TXT` — input file (`.m3u,.m3u8,.txt`).
5. Voltar: `← Voltar para conta Xtream`.
- Links sob o formulário Xtream (`#loginLinks`): `Usar lista M3U` / `← Conta salva` (este só quando há conta salva). Estilo final `.login-link`: bloco largo, fundo `#14141d`, borda `#3a3a4e`, raio 10px, padding `11px 12px`, `.9rem` 700, centrado (a camada antiga era link sublinhado `#fca5a5`).

### 1.6 Ações da entrada (`#loginOpts`)

Dois botões largos (`.login-opt`: fundo `#14141d`, borda `#2e2e3e`, raio 10px, padding 12px, `.92rem` 700):
- `📱 Ativar com QR Code` (`#bQrClient`)
- `🧑‍💼 Ativar cliente (vendedor)` (`#bSeller`)
- (Há ainda a entrada Stalker: `#bStalker`, painel §1.8.)

### 1.7 Painel QR do cliente — `#qrClient` (`.login-panel`: gradiente `#1d1d29→#101017`, borda `#343446`, raio 14px, padding `18px 14px`, centrado)

- Título: `Mostre este código ao vendedor` (`1rem` 900).
- QR 220×220 (`#qrImg`).
- Código de 6 letras: `2rem` 900, `letter-spacing:6px`, cor `#ff1e29` (`#qrCodeTxt`, placeholder `------`).
- Ajuda: `Mande a foto deste código para o vendedor. Aguardando ele enviar sua lista...` (`#qrStatus`).
- Botões: `↻ Refazer QR Code` (switch) e `Cancelar` (vermelho largo). Polling a cada 3s até 10 min; ao vendedor enviar, entra sozinho e o código é apagado.

### 1.8 Painel do vendedor — `#sellerPanel` / Stalker — `#stalkerPanel`

- Vendedor: título `Ativar cliente (vendedor)`; campos na ordem: `Código da foto do cliente` (`#sCode`), servidor/host (`#sHost`), usuário (`#sUser`), senha (`#sPass`); botão enviar lista (`#bSendList`), status (`#sellerStatus`), fechar (`#bSellerClose`).
- Stalker: campos portal (`#sPortal`) e MAC (`#sMac`); botões entrar (`#bStalkerEnter`) e fechar (`#bStalkerClose`).

### 1.9 Gerenciar contas/perfis — `#manageView` (tela cheia fixa, fundo `var(--bg)`, z 8500)

- Cabeçalho com `← Voltar` (`#bMngBack`) e lista `#manageList` de contas salvas (renomear/excluir; exclusão é a `.picker-del` no seletor). Dados locais: `localStorage` `wp_sr` = conta ativa `{t:'xt',h,u,p}` / `{t:'ur',u}` / `{t:'st',h:portal,u:mac,p:''}`; `wp_accounts` = array de contas; `wp_servers`/`wp_nhosts` = recentes.

---

## 2. Início (Home) — `#homeHub` (`.home-3d`)

Grade: base 2 colunas / `max-width:820px`, padding `16px 12px 72px`, gap 14px; em paisagem/TV (≥1100px ou landscape): sem teto de largura, e a camada larga usa `max-width:1360px`, 4 colunas, gap 20px, padding 28px. Todos os blocos abaixo ocupam a largura toda (`grid-column:1/-1`), NESTA ordem:

1. **Banner da marca** (`.home-top-banner`): cartão raio 16px, gradiente `linear-gradient(155deg, rgba(229,9,20,.24), #181824 58%, #0d0d14)`, borda `1px solid rgba(255,255,255,.18)`, padding `14px 12px`, marca `X PRO` 3D centrada. (Marca d'água da logo também aparece sobre a Home na v41.)
2. **Navegação principal** (`.nf-topnav`, fileira rolável, gap 8px): botões `.btn`, o ativo em vermelho:
   `⊞ Início` (ativo) · `📡 Ao Vivo` · `🎬 Filmes` · `📺 Séries` · `⚽ Futebol` · `⭐ Favoritos`
3. **Ações do topo** (`.home-top-actions`): `⏺ Gravações` (`#bTopRec`) e `⬇ Downloads` (`#bTopDl`), `.top-act` flexíveis, `.8rem`. (Guia EPG e Multi-tela foram REMOVIDOS desta fileira na v22 — não recriar.)
4. **Herói** (`.nf-hero`): largura toda, `min-height:230px`, **raio 12px**, fundo gradiente `linear-gradient(160deg,#3a0a0e,#141414 70%)`, imagem de fundo absoluta (`object-fit:cover`, opacidade .55) + véu `linear-gradient(180deg, rgba(0,0,0,.05) 40%, rgba(0,0,0,.55))`; conteúdo ancorado embaixo (padding `18px 16px`):
   - Tag: `Nº 1 EM ALTA HOJE` — pill fundo `var(--rd)`, branco, `11px` 900, padding `3px 8px`, raio 4px (texto muda conforme o destaque).
   - Título: `26px` 900, linha 1.1 (padrão sem dados: `X Pro`).
   - Sinopse: `12px`, `#d4d4d8`, máx. 3 linhas (padrão: `Filmes, séries e canais ao vivo em um só lugar.`).
   - Botões: `▶ Assistir` (branco, fundo `#fff`/texto `#000`) e `+ Minha Lista` (`.btn` padrão).
5. **Fileiras horizontais** (`.nf-row`: flex rolável lateral, gap 0 — o espaçamento é a margem de 10px do cartão; título `.nf-row-title`: `15px` 900, margem `16px 0 8px`, com barrinha vertical vermelha 4×15px à esquerda). Ordem e títulos EXATOS:
   1. `🏆 Top 10 da semana` (oculta até haver dados)
   2. `▶ Continuar assistindo` (oculta se vazio)
   3. `⚽ Jogos de hoje` (oculta se vazio)
   4. `Para você`
   5. `Em alta`
   6. `Filmes`
   7. `Séries`
   8. `Canais ao vivo`
   9. `🆕 Recém-adicionados` (oculta se vazio)
   - **Cartão da fileira (`.nf-card`)**: 104px de largura, sem fundo/borda; capa 2:3, raio 6px, fundo `#111`; título ABAIXO da capa (`12px` 800, branco, máx. 2 linhas). Foco: escala 1.06; hover/foco da capa: anel `2px var(--rd)` + glow.
   - Variante canal ao vivo (`.nf-card-live`): 150px, capa 16:9.
   - Variante Top 10 (`.nf-card.top10`): número gigante 44px 900 branco com contorno preto sobre a base da capa.
   - Variante futebol (`.nf-card-fut`): 176px, cartão `#181822` borda `#2e2e3d` raio 10px padding 10px — liga (10px 900 `#a1a1aa` maiúsculas), escudos 30×30 + nomes 11px 800, placar 15px 900, selo (pill `#27272a`; ao vivo = `var(--rd)`), canal sugerido 11px 800 `#fca5a5`.
   - **Sem sinopse na Home** (regra do produto: sinopse só na grade e no detalhe).

---

## 3. Casca do app — `#appView`

- **Barra de navegação** (`.nav-bar`): fundo `#0e0e15`, borda inferior `var(--bd)`, padding `6px 8px`, flex rolável gap 5px, sticky (top 46px). Botões: `⊞ Início` (`#bHome`) + seções (a ativa em `.red`): `📡 Ao Vivo` · `🎬 Filmes` · `📺 Séries` · `⚽ Futebol` · `📅 Guia` · `📻 Rádio` · `⭐ Favoritos`. (Diferença para a Home: aqui existem Guia e Rádio.)
- **Busca global** (`.search-row`): fundo `#0e0e15`, borda inferior, padding `6px 8px`; campo único `#iSr` placeholder `Buscar canal, filme ou série...`. A busca filtra a seção atual (canais/filmes/séries/favoritos usam a mesma grade §4/§5).
- Área útil (`.split`): altura `calc(100dvh - 136px)`, sem rolagem externa (cada coluna rola por dentro).

---

## 4. Ao Vivo — `#gridView.split.live-3col`

Layout em colunas (flex linha). Proporções-base do modo 3 colunas: categorias 24% / canais 34% / prévia 42%. **Proporções efetivas nas camadas finais (TV e retrato)**: categorias **32%** / prévia **68%**, com a coluna de canais OCULTA (`display:none`) — ela vira painel sobreposto (`.mid-col.expanded`: absoluta, largura 62%, fundo `#0b0b10`, sombra `8px 0 24px rgba(0,0,0,.6)`, z 30) ao expandir. No Compose, reproduzir o comportamento final: 32/68 + canais como overlay de 62%.

### 4.1 Coluna de categorias (`.left-col`)

- Fundo `#0b0b10`, padding 8px, coluna gap 6px, borda direita `1px solid var(--bd)`.
- Cabeçalho (`.strow`, sticky): `Categorias` + contador `#cnT` (`.66rem`, `var(--mt)`).
- Atalhos rápidos `#liveQuick` (coluna gap 5px) acima da lista.
- Itens (`.cat-btn`): largura toda, fundo `#181822`, borda `1px solid #2e2e3d`, **raio 7px**, padding `9px 10px`, `.76rem` 800, texto à esquerda + contador à direita; **ativo: fundo/borda `var(--rd)`, texto branco, sticky no topo**.

### 4.2 Coluna de canais (`.mid-col`)

- Mesmo fundo/padding da esquerda; cabeçalho `Canais` + `#midC`.
- Estado vazio literal: `Escolha uma categoria à esquerda. Toque 1x para ver a prévia, 2x para tela cheia.` (`.62rem`, `#a1a1aa`).
- Itens (`.item-btn`): fundo `var(--cd)`, borda `var(--bd)`, raio 7px, padding `7px 8px`; selecionado: borda `#fff`, fundo `#262634`; tocando: borda `var(--rd)`, fundo `#291218`.

### 4.3 Coluna de prévia (`.right-col` → `#liveRight`)

Fundo `var(--pn)`, padding 8px, coluna gap 8px. De cima para baixo:

1. **Player pequeno (`#vbox`, `.vbox`)**: preto `#000`, **raio 8px**, borda `1px solid var(--bd)`; **proporção travada 16:9** (`aspect-ratio:16/9; height:auto`) — largura `min(100%, 133.33dvh)` centrada. (Valores antigos 190/210px foram substituídos pela regra 16:9 na v40/v41.)
   - Overlay parado (`.ov`, fundo `rgba(9,9,12,.88)`, centrado): micro `X PRO • @williannn0921` (`.62rem` 900 `var(--rd)`), forte `Pronto para reproduzir` (`.78rem`), sub `Toque em uma categoria e escolha o canal` (`.66rem` `var(--mt)`); em erro, botões `🔄 Tentar de novo` (vermelho) / `📲 Externo` + link `📲 Abrir em outro player`.
   - HUD (só em tela cheia/hover, gradiente preto→transparente): linha título do canal (`1rem`) + `✕ Sair` (vermelho); linha de botões: `⏯ Play/Pause` · `⏮ Ant` · `Próx ⏭` · `🔄 Recarregar` · `📲 Externo` · `📺 Transmitir` · `⚡ 1x` · `😴 Timer` · `📊 Stats` · `⏪ -30s` · `+30s ⏩` · `▶ Ao vivo` · `🗔 Janelinha` · `⏺ Gravar` · `🎧 Áudio/Legenda`.
   - Painel de rádio (quando o canal é rádio): `🎵` 2.2rem + nome + `Tocando só o áudio — pode apagar a tela.` + `⏯ Play/Pause`.
   - Linha de stats oculta: `📊 —`.
2. **Badges**: selo de status (padrão `PRONTO`, `.bdg.red`) + `@williannn0921`.
3. **Título EPG**: `Guia de Programação` (`.ptitle` `.92rem` 900).
4. **Descrição**: `Abra uma categoria à esquerda e selecione um canal para assistir sem travar.` (`.psyn`).
5. **Guia do canal aberto (`#epgGuide`)**: lista vertical (gap 4px) de `.epg-guide-row` — fundo `#1c1c28`, borda `#2a2a3a`, raio 8px, padding `6px 8px`, `.74rem`; horário em `#fbbf24` 700; programa atual: borda `#e50914`, fundo `#2a1215`, com barra de progresso (trilha `#2a2a3a` 4px, preenchimento `#e50914`). Mostra o programa no ar + próximos, só do canal aberto.
6. **Ações do canal (`.pacts`)**: `⏯ Play/Pause` · `⛶ Tela Cheia` (vermelho) · `⏺ Gravar` · `☆ Favoritar` · `⚙ AUTO` (qualidade) · `📲 Externo` · `📺 Transmitir`.
- Fluxo: canal abre PRIMEIRO no player pequeno; tela cheia é ação explícita.

---

## 5. Filmes e Séries — grade VOD (`#gridView.split.vod-side`)

Mesma casca §3 (nav + busca). Layout final efetivo: **coluna de categorias à esquerda 31%** (24% na camada larga ≥1100px) + grade à direita flexível. Em celular retrato, ao escolher a categoria a lista de categorias some e ficam só as capas (botão `← Categorias` volta) — na TV as categorias permanecem.

### 5.1 Coluna esquerda

Idêntica à §4.1 (`.cat-btn`), com cabeçalho da seção (Filmes/Séries) + contador.

### 5.2 Área de capas (`#vodRight`)

- Linha de topo: botão `← Categorias` (`#bVodCats`, oculto no modo lado a lado) + título da categoria (`#vodCatTitle`, `.74rem` branco 800, padrão `Capas`) + contador `#vodCount`.
- **Grade (`.poster-grid`)**: base 3 colunas gap 8px; no modo lado a lado efetivo: **2 colunas** (retrato/TV pelas camadas finais) e **4 colunas** na camada larga ≥1100px; camadas amplas chegam a 6–7 colunas em larguras maiores. Gap amplo: 14px.
- **Cartão (`.poster-card`)**: fundo `#181822`, borda `1px solid #2d2d3c`, **raio 8px**, padding 5px, coluna gap 5px, texto à esquerda:
  - Capa (`.poster-img`): largura toda, **proporção 2:3**, raio 6px, fundo `#181822`, `object-fit:cover`.
  - Título (`.poster-ttl`): ABAIXO da capa, `.69rem` 800, máx. 2 linhas.
  - Subtítulo (`.poster-sub`): `.58rem`, `var(--mt)`, 1 linha com reticências (ano/qualidade quando há).
- Não há chips de categoria: a navegação é a coluna de categorias. Busca usa o campo global §3.

---

## 6. Detalhe de filme e de série — `#detailView` (`.det-wrap`)

Coluna gap 12px, padding 12px; base `max-width:820px` centrada; em paisagem/TV: largura toda sem teto (camada larga: `max-width:1320px`). Ordem dos blocos:

1. `← Voltar` (`#bBack`).
2. **Painel principal (`.panel`)**:
   - Linha do topo (`.det-top`, flex gap 12px): capa (`.det-cover`) **96×136px**, raio 7px, fundo `#111`, borda `var(--bd)`, `object-fit:cover`; ao lado: badges (`#dBdg`, §0.5), título (`.ptitle` `.92rem` 900, `#dTitle`), sinopse (`.psyn` `.74rem` `#d4d4d8`, linha 1.42, altura máx. 135px com rolagem própria) — metadados (ano, duração, gênero, nota) entram como badges/texto neste bloco; a nota também aparece no selo `#dRate` (oculto se vazio).
   - **Botões (`.pacts`)**, nesta ordem: `▶ Assistir` (BRANCO `.wht`) · `▶ Continuar` (vermelho, oculto sem progresso) · `⏯ Play/Pause` · `☆ Favoritar` · `📲 Externo` · `📺 Transmitir` · `⬇ Baixar` · `▶ Trailer` (oculto sem trailer).
   - **Elenco (`#castBox`, painel interno oculto se vazio)**: título `Elenco` + fileira horizontal de atores (`.cast-row`; avatar circular com inicial — `.cast-ball` 72×72 na tela do ator).
3. **Player pequeno do detalhe (`#detPlayerWrap`, painel oculto até assistir)**: `#vboxVod.vbox.big` — mesmo visual do §4.3, **16:9** (largura `min(100%,124.44dvh)`), overlay `Player VOD` / `Abrindo mídia...`; HUD: título + `✕ Sair`; botões `⏯ Play/Pause` · `📲 Externo` · `📺 Transmitir` · `😴 Timer` · `📊 Stats` · `🎧 Áudio/Legenda` · `🗔 Janelinha` · `🎚 Sinc. áudio`; abaixo do player: `⚡ 1x` (velocidade), `🖥 Ajustar` (fit), download (`#vDl`).
4. **Relacionados (`#relBox`, painel — só filme)**: título dinâmico `#relTitle` (padrão `Filmes relacionados`) + fileira horizontal estilo Home (`.nf-row` com `.nf-card`).
5. **Temporadas e Episódios (`#serBox`, painel — só série)**: título literal `Temporadas e Episódios`; `#seaRow` = botões de temporada em linha (wrap); `#epList` = lista vertical (gap 6px) de episódios (`.item-btn`: número/título + ação de play; episódio segue o mesmo padrão visual de item).
6. Tela do ator (`#castView`, mesma `.det-wrap`): `← Voltar`, painel com avatar 72×72 + nome + contagem, e grade `.poster-grid` com a filmografia.

---

## 7. Busca

- Não há tela separada: é o campo global `#iSr` (§3), placeholder `Buscar canal, filme ou série...`, sempre visível sob a nav-bar dentro do `#appView`.
- Digitar filtra ao vivo a seção ativa: Ao Vivo filtra categorias/canais; Filmes/Séries filtram a grade de capas; Favoritos filtra os favoritos. O resultado usa exatamente os mesmos cartões das seções (§4.2/§5.2).

## 8. Favoritos

- Entradas: `⭐ Favoritos` na nav da Home e na nav-bar do app (seção `favs`).
- Renderiza na mesma casca/grade das seções (canais, filmes e séries favoritados, com os mesmos cartões `.item-btn`/`.poster-card`); estrela vem dos botões `☆ Favoritar` (Ao Vivo e Detalhe), que viram dourados (`--gd`) quando ativos.
- Persistência local: `wp_fv`. Sem favoritos, a grade fica vazia (sem texto de boas-vindas próprio no HTML — o conteúdo é gerado por JS).

## 9. Futebol — `#futebolView` (contexto da Home)

- Cabeçalho: `⚽ Futebol` + contador `0 jogos`.
- Abas: `Hoje` (ativa) / `Amanhã` (`.fut-tab`, ativa = `.red`-equivalente `.active`).
- Chips de ligas (`#futLeagues`), status vazio `Carregando jogos de hoje...`, lista de jogos em coluna (gap 8px) com cartões no padrão `.nf-card-fut` (§2).

## 10. Configurações — `#settingsView`

Overlay fixo de tela cheia: fundo `rgba(0,0,0,.92)`, z 9000, rolagem própria, padding 14px. Caixa (`.set-box`): `max-width:640px` centrada, fundo `var(--pn)`, borda `var(--bd)`, **raio 14px**, padding 16px, coluna gap 16px.
Cabeçalho: `⚙️ Configurações` (`18px` 900) + `← Voltar` (dentro das seções) + `✕ Fechar`.

**Menu** (título `Escolha uma área para configurar`; lista vertical `.set-col`, um botão `.set-opt` por linha, NESTA ordem):

1. `🌐 Idioma`
2. `🎨 Tema`
3. `📺 Player`
4. `🔒 Controle parental`
5. `🧹 Limpar dados`
6. `🧪 Testes`
7. `💾 Backup e restauração`
8. `🔄 Sincronizar entre aparelhos`
9. `📺 Duas listas ao mesmo tempo`
10. `📡 Transmitir para a TV`
11. `⚙️ Gerenciar canais`
12. `🛰 Portal Stalker (MAC)`
13. `ℹ️ Sobre / ID do aparelho`
14. `💳 Renovar mensalidade`

**Seções** (título `.set-sec-t`: `13px` 900 maiúsculas, `letter-spacing:1px`, cor `var(--rd)`; nota `.set-note`: `12px` `var(--mt)`; opção selecionada `.set-opt.sel`: borda `var(--rd)` + anel `0 0 0 2px var(--rd)`):

- **Idioma**: `Português` · `English` · `Español`.
- **Tema**: `X Pro` (ponto `#e50914`) · `Netflix` (`#e50914`) · `Prime Video` (`#00a8e1`) · `Disney+` (`#0063e5`) · `Verde` (`#10b981`) — valores na §0.3.
- **Player/Reprodução** (`setSecPlay`): `Reprodução automática do próximo episódio` (auto-next, `wp_autonext`), opção "primeiro episódio" (`wp_npfirst`), multi-tela/notificações conforme botões `#bAutoNext`, `#bNpFirst`.
- **Controle parental**: status (`Bloqueio ATIVADO: canais e categorias adultos pedem o PIN.` / `Bloqueio DESATIVADO.`), nota `O PIN bloqueia canais e categorias adultos neste aparelho. É um bloqueio local simples, não é segurança de servidor.`, botões `Definir PIN` / `Alterar PIN` / `Desativar bloqueio`; campo de PIN: 120px, `18px`, `letter-spacing:6px`, centrado. Modal de PIN: `Digite o PIN` / `Este conteúdo é bloqueado pelo controle parental.` / erros `PIN errado.` e `Digite 4 números.`
- **Limpar dados**: `Limpar histórico de navegação` · `Limpar assistidos / Continuar assistindo` · `Limpar cache`, com confirmações `Apagar o histórico de navegação?` / `Apagar os assistidos e o Continuar assistindo?` / `Apagar o cache (capas e listas guardadas)?` e retornos `Histórico de navegação apagado.` etc. (Nunca apaga `wp_accounts` nem a chave TMDB.)
- **Testes** (`setSecSpeed`): `🌐 Teste de velocidade` + teste de player (`#bSpeedTest`, `#bNpTest`, resultado `#speedResult`), log de diagnóstico (`#bDiagLog` → tela `#diagView` com copiar/limpar/voltar).
- **Backup e restauração**: exportar (`#bBackupExport`), copiar (`#bBackupCopy`), salvar arquivo (`#bBackupFile`), importar por texto (`#backupText` + `#bBackupImportTxt`), status (`#backupStatus`).
- **Sincronizar entre aparelhos**: ativar/desativar (`#bSyncToggle`), sincronizar agora (`#bSyncNow`), status (`#syncStatus`).
- **Duas listas ao mesmo tempo**: escolher segunda lista (`#bMultiPick`), ligar (`#bMultiOn`) / desligar (`#bMultiOff`).
- **Transmitir para a TV**: status + nota literal longa começando `Transmitir (Chromecast) manda só o vídeo para a TV; o celular vira o controle...` (texto completo no dicionário i18n `castNote`).
- **Gerenciar canais** (`#bSetManage` → `#manageView` de canais) e **Portal Stalker (MAC)** (`#bSetStalker` → painel §1.8).
- **Sobre / ID do aparelho**: `Endereço MAC / ID do dispositivo` + ID (`#setDeviceId`) + nota `O Android não permite que o aplicativo leia o MAC real do Wi-Fi. Este é um ID estável criado na instalação, usado para ativação e suporte.`
- **Renovar mensalidade**: chave Pix (`#pixKeyTxt`) + botão copiar (`#bPixCopy`) + texto de expiração (`#pixExpTxt`).

## 11. Telas auxiliares (mesma casca visual)

- **Guia EPG 7 dias** (`#epgView`, tela cheia fixa): `📅 Guia de Programação — 7 dias`, `← Voltar`, chips de dias e de categorias, prévia do programa (título/meta/descrição + `▶ Assistir` vermelho, `🔔 Lembrar`, `⏺ Gravar`, `Fechar`), grade `.epg-row` (canal 110px + células; atual = `#2a1215`/borda vermelha; vazia = tracejada `#71717a`), paginação `← Anterior` / `Próxima →`, seção `🔔 Meus lembretes`.
- **Rádio** (`#radioView`): contador + lista; **Gravações** (`#recView`), **Downloads** (`#dlView`), **Multi-tela** (`#mvView`, sem entrada visível desde a v22), **Diagnóstico** (`#diagView`) — todas tela cheia fixa, fundo `var(--bg)`, cabeçalho com `← Voltar`.
- **Modal de saída** (`#exitModal`): botões `Continuar` e `Sim, Fechar` (vermelho). (Na Home do app, Voltar NÃO abre este modal — regra de navegação por passos.)
- **Toast** (`#toast`): texto curto inferior.
- **Aviso de rotação** (`#rotateHint`, celular retrato): frase exata `Para melhor aproveitamento de entretenimento, vire o telefone.` + botões ativar rotação / continuar mesmo assim.

## 12. Raios de canto — resumo

| Elemento | Raio |
|---|---|
| Botão `.btn`, campo, `.panel`, player pequeno | 8px |
| Cartão poster/categoria/item | 8px / 7px / 7px |
| Capa dentro do cartão / capa do detalhe | 6px / 7px |
| Herói | 12px |
| Cartão de perfil no seletor / caixa de configurações / painel de login | 16px / 14px / 14px |
| Ícone do app no login | 22px |
| Avatar / setas do carrossel / chip de servidor | 50% (círculo) / 50% / 999px |
| Tag do herói / badge | 4px |

## 13. Chaves locais relevantes ao visual/estado

`wp_sr` (conta ativa), `wp_accounts`, `wp_servers`, `wp_theme`, `wp_lang`, `wp_fv` (favoritos), `wp_resume` (continuar assistindo), `wp_hist`, `wp_pin`, `wp_device_id`.
