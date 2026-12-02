---
tags: [Documentation/ADR]
status: accepted
date: 2026-12-02
---

# ADR-0012: Redundância do relay (mais de um Mac servindo o mesmo grupo)

> **Resumo:** relay **primário + reservas**. Os reservas copiam do primário só a identidade (aparelhos, tokens, grupos); os aparelhos conhecem a lista de relays e vão todos para o primeiro que responde, na mesma ordem. Itens pendentes não são replicados.

## Contexto
Com o [ADR-0011](ADR-0011-relay-embedded-in-mac-app.md), qualquer Mac com o app pode ser relay, mas cada relay é uma ilha: `devices.json` (tokens e grupos) e `items/` vivem só nele, e cada aparelho conhece um único `relayBaseURL`. Se o Mac mini cai, desliga ou perde o Tailscale, tudo para: clipboard, inbox, arquivos ao vivo, terminal, Copilot, mouse e espelhamento.

O relay tem dois tipos de estado:
- **Durável:** `devices.json` (aparelhos, tokens, grupos) e `items/` (store-and-forward, retenção de 7 dias).
- **Ao vivo, só em memória:** websockets (`/ws`), proxy de arquivos e comandos (`fs_request`, pull/respond), pipes de input (ADR-0008) e pareamentos em andamento.

O estado ao vivo só funciona se **os dois lados estão no mesmo relay**: um `exec` do celular para o Mac precisa que ambos tenham o websocket aberto no mesmo processo. Isso define o problema.

## Requisitos
- Se o relay principal cair, o grupo continua funcionando em outro Mac sem parear de novo.
- Nenhum serviço externo pago (mesmo critério do ADR-0001).
- Sem configuração manual em cada aparelho a cada troca.
- Não piorar a segurança: tokens continuam só na tailnet.

## Opções

### 1. Ativo-ativo com federação
Todos os relays aceitam conexões e repassam entre si as mensagens para aparelhos conectados em outro relay.
- **Prós:** nenhum aparelho precisa trocar de relay; balanceia carga.
- **Contras:** exige um protocolo relay↔relay para tudo que é ao vivo (fs, exec com streaming, input/espelhamento com latência baixa), descoberta de quem está onde, e consistência de `devices.json` com escrita nos dois lados (pareamento, desparear, merge de grupos). É de longe a mais complexa, e o ganho real é pequeno para 4 a 5 aparelhos.

### 2. Primário + reservas com failover nos clientes (recomendada)
- O primário é o único que aceita escrita de identidade (pair, unpair, merge de grupos).
- Cada reserva puxa periodicamente (por exemplo a cada 60 s, e por push via `/ws` quando houver `devices_changed`) um snapshot de identidade do primário: `GET /admin/replica` com `X-Admin-Secret` compartilhado. Ele traz `devices.json` e a lista de relays.
- Os aparelhos guardam a **lista ordenada** de relays (vem em `/devices` ou num `GET /relays` novo) e se conectam ao **primeiro que responde a `/healthz`**, voltando para o primário quando ele volta (re-check a cada 30 s com o pipe já ocioso).
- Como todos seguem a mesma ordem, todos acabam no mesmo relay, e o estado ao vivo continua funcionando sem federação.
- Num reserva, pareamento novo fica desabilitado (retorna 503 "relay em modo reserva"); o resto funciona.
- **Itens pendentes** não são replicados: no failover, a inbox antiga fica no primário até ele voltar (os aparelhos guardam o `item_id` que já viram, e o cliente consulta os dois ao voltar). Clipboard é efêmero mesmo; arquivos grandes continuam no primário.
- **Prós:** mudança pequena no Go (um endpoint de leitura, um loop de réplica, modo reserva) e nos clientes (lista + seleção). Reaproveita tokens, então não há novo pareamento.
- **Contras:**
  - Partição (um aparelho alcança o primário e outro não) divide o grupo temporariamente. Mitigação: o cliente só desce para o reserva após 2 falhas seguidas de `/healthz` em cerca de 20 s, e o reserva avisa via `/ws` quando o primário voltou.
  - Pareamentos novos só com o primário no ar.

### 3. Failover manual
Trocar `relayBaseURL` à mão, com os dados copiados periodicamente por rsync.
- **Prós:** quase nada de código.
- **Contras:** viola "sem configuração manual a cada troca"; ninguém vai fazer isso pelo celular no meio do dia.

### 4. Endereço único flutuante (Tailscale Services / VIP)
Um nome único na tailnet que aponta para o Mac saudável.
- **Prós:** os clientes não mudam.
- **Contras:** o Tailscale Services ainda depende de plano e ACL específicos e não tem health-check fino controlado por nós; continua precisando da réplica de identidade da opção 2. Pode complementar a opção 2 no futuro, mas não a substitui.

## Decisão
Opção 2. Implementação em fases:
1. **Relay (Go):**
   - `IDROID_ROLE=primary|replica` e `IDROID_PRIMARY_URL`.
   - `GET /admin/replica` no primário; loop de réplica no reserva, com escrita atômica de `devices.json`.
   - Bloqueio de pair e unpair no reserva.
   - `GET /relays`, que devolve a lista ordenada vinda de `IDROID_RELAYS`.
2. **App Mac:**
   - Settings → Relay ganha "Papel: principal / reserva de …", com o endereço do primário e o admin secret colado (ou lido pelo pareamento com o primário).
   - O cliente do Mac passa a usar a lista de relays.
3. **Android:** mesma seleção de relay no `RelayClient`/serviço de fundo; indicador "usando relay reserva" na tela de aparelhos.
4. **Teste:** derrubar o agente no mini (`launchctl bootout`) e conferir se, em até 30 s, clipboard, terminal e Copilot funcionam pelo MacBook; religar e conferir a volta.

## Consequências
- Um segundo Mac sempre logado com o Idroid passa a ser útil (MacBook em casa, por exemplo), mas só serve de reserva enquanto estiver ligado e no Tailscale.
- O admin secret passa a ser compartilhado entre relays. Ele continua fora do git, no plist de cada Mac (0600).
- Os dois apps precisam ser atualizados juntos com o relay; um cliente antigo continua preso ao `relayBaseURL` único e não faz failover, mas segue funcionando enquanto o primário estiver no ar.

| Data | Status | Nota |
|---|---|---|
| 2026-12-02 | proposed | Proposta: primário + reservas com failover nos clientes. |
| 2026-12-02 | accepted | Fases 1–3 implementadas (relay, Mac, Android). Diferenças da proposta: réplica a cada 30 s (sem push); a lista de relays é configurada só no principal (`IDROID_RELAYS`) e vai junto no snapshot; `use_primary` é enviado pelo reserva a cada sync bem-sucedido enquanto houver aparelhos conectados nele; 401 de um reserva nunca desfaz o pareamento no cliente. Fase 4 (teste real com dois Macs) pendente. |
