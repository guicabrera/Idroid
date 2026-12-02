---
tags: [Documentation/ADR]
status: accepted
date: 2026-12-02
---

# ADR-0011: Relay embutido no app Mac

> **Resumo:** o binário Go do relay passa a ir dentro do `Idroid.app` (`Contents/Helpers/idroid-relay`) e o app o instala como LaunchAgent por Settings → Relay. O podman fica como alternativa para desenvolvimento.

## Contexto
O relay rodava em podman no Mac mini ([ADR-0001](ADR-0001-transport-and-relay-architecture.md)): exige a VM do podman de pé, compose e `.env` à mão. O relay é Go puro (só `gorilla/websocket`), compila estático e já lê toda a configuração de variáveis de ambiente.

## Decisão
- `macos/scripts/bundle.sh` compila o relay (`CGO_ENABLED=0`, arm64) para `Contents/Helpers/` e o assina com a mesma identidade do app; no `--install`, faz `launchctl kickstart -k` do agente se ele existir.
- Settings → Relay ("Este Mac é o relay") grava `~/Library/LaunchAgents/com.idroid.relay.plist` (0600, contém o admin secret) apontando para `/Applications/Idroid.app/Contents/Helpers/idroid-relay`, com `IDROID_LISTEN_ADDR=<tailscale ip -4>:8443`, `KeepAlive` e `ThrottleInterval` 10 s (espera o Tailscale no login). Desligar remove o agente e nunca apaga os dados.
- LaunchAgent em vez de `SMAppService.agent`: o plist precisa do secret, que não pode ir fixo no bundle; e em vez de processo filho: o relay precisa continuar com o app fechado.
- Dados em `~/Library/Application Support/idroid-relay` (padrão do relay). Migração do podman: `macos/scripts/migrate-relay-from-podman.sh` copia `/data` (devices.json + items), reaproveita secret e endereço do `relay/.env` — os aparelhos não percebem a troca. O volume do podman fica como backup/rollback.

## Consequências
- Atualizar o app atualiza o relay (curta queda durante o kickstart).
- Instalar um build sem `Contents/Helpers/idroid-relay` derruba o relay (KeepAlive fica tentando): todo build do app Mac precisa sair de um commit com esta mudança.

| Data | Status | Nota |
|---|---|---|
| 2026-12-02 | accepted | Relay embutido + migração do podman mantendo dados e tokens. |
