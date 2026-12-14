# X Pro Player (Kotlin)

Player Android/TV da XPro Software (Kotlin + Compose), universal para
servidores Xtream/M3U. Código aberto para compilar no GitHub Actions
(minutos ilimitados em repo público).

- A chave do TMDB **não** fica no código: vem do segredo
  `TMDB_API_KEY` do CI (ou da variável de ambiente local) via
  BuildConfig. Sem ela, fundos/notas do TMDB ficam vazios.
- Portões do CI antes do APK: ktlint, detekt, testes do `:core`,
  desenho de todas as telas (Robolectric), emulador AVD com soak e
  prova de foco de TV 1920x1080 com D-pad (prints como artefato).
- O APK do CI é build de teste pro aparelho (assinatura debug).
  Publicação/Downloader só com OK do dono.
