# Aniteca (Android)

## Atualização dentro do app (0.10.0)
Só precisa ser feito UMA vez:
1. **Chave "Aniteca"**: Android Studio > Build > Generate Signed App Bundle / APK > APK > Create new... (arquivo `aniteca.jks`, alias `aniteca`). Guarde o `.jks` em 2 lugares. NÃO coloque no repositório.
2. **Segredos no GitHub** (repositório > Settings > Secrets and variables > Actions): `KEYSTORE_BASE64` (o .jks em base64), `KEYSTORE_PASSWORD`, `KEY_ALIAS` (aniteca), `KEY_PASSWORD`.
   - Windows (PowerShell): `[Convert]::ToBase64String([IO.File]::ReadAllBytes("aniteca.jks")) | Set-Clipboard`
   - Linux: `base64 -w0 aniteca.jks`
3. Em `Backend.kt`, `GITHUB_REPO` já está como `murilolgc/Aniteca`: crie o repositório com o nome exato `Aniteca` e público (se usar outro nome, troque aqui).
4. Primeira instalação: desinstale o Aniteca antigo (chave de teste diferente), instale o APK baixado da Release do GitHub e entre na conta (a nuvem restaura tudo; downloads offline se perdem).

A cada versão nova:
1. `app/build.gradle.kts`: aumente `versionCode` e troque `versionName`; em `Backend.kt`, troque `APP_VERSION` (o mesmo número); acrescente a versão em `Changelog.kt`.
2. Escreva o que mudou em `RELEASE_NOTES.md` (é o texto que aparece no app).
3. `git commit`, `git tag v0.10.1`, `git push --tags`. O Actions confere se a tag bate com o `versionName`, compila o APK assinado e cria a Release.
4. Nos celulares, o Aniteca avisa ao abrir. Toque em Baixar e atualizar > Instalar agora.
Importante: no celular, instale só APKs vindos do GitHub. Rodar pelo Android Studio usa outra chave e o Android recusa atualizar por cima.

1. (De novo na 0.9.0, por causa de tags, descrição, favoritos e da aparência salva na conta.) Supabase > SQL Editor: cole TODO o `supabase_completo.sql` e clique em Run (pode rodar de novo quando atualizar o app; não apaga nada).
   Ele cria as tabelas, as regras de segurança (cada pessoa só vê as próprias linhas) e as permissões (GRANT) que o Supabase exige desde 30/10/2026.
   A URL e a chave publishable já estão em `Backend.kt`.
2. Android Studio: File > Open nesta pasta. Celular ligado por USB: botão Run. Ou Build > Generate App Bundles or APKs > Generate APKs.
3. GitHub (opcional): suba a pasta, troque GITHUB_REPO em `Backend.kt`; cada push gera o APK em Actions; tag v0.9.0 cria um Release.
4. No app: Ajustes > Conta e nuvem > Testar a nuvem. Tudo com ✓ = nuvem funcionando.

## Novidades da 0.9.0
- Rode de novo o `supabase_completo.sql` (novas colunas de tags/descrição/favorito e a tabela `prefs` da aparência).
- Downloads em segundo plano: o app pede permissão de notificação (Android 13+) para mostrar o andamento.
- Botão de download: toque durante o download = cancela e apaga; botão azul = interrompido, toque retoma (segurar cancela).
