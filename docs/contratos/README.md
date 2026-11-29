# Contratos do Financeiro para o infra-integrador-2026

Esta pasta guarda as versões novas dos arquivos que o Financeiro mantém no `infra-integrador-2026`.
Elas são preparadas e validadas aqui, junto com o código, e depois copiadas para o infra num pull
request, como pede o RNF-07 (contrato e código mudam juntos).

## O que vai para onde

| Arquivo daqui | Destino no infra | Versão |
|---|---|---|
| `financeiro.yaml` | `contratos/financeiro.yaml` | OpenAPI 0.4.0 → **0.5.0** |
| `financeiro.asyncapi.yaml` | `contratos/financeiro.asyncapi.yaml` | AsyncAPI 0.3.0 → **0.4.0** |
| `financeiro.views.md` | `contratos/financeiro.views.md` | + `vw_pub_cobrancas_v2` |
| `permissoes-financeiro.yaml` | `permissoes/financeiro.yaml` | 17 → 40 permissões |
| `modulo-financeiro.json` | `modulos/financeiro.json` | submenu com as 9 telas novas |
| `emails/financeiro/portal-acesso.txt` | `emails/financeiro/portal-acesso.txt` | modelo novo |

Todos foram validados com as mesmas ferramentas do workflow `Validar` do infra:

```bash
npx --yes @redocly/cli@1 lint docs/contratos/financeiro.yaml --config ../infra-integrador-2026/redocly.yaml
npx --yes @asyncapi/cli@3 validate docs/contratos/financeiro.asyncapi.yaml
npx --yes ajv-cli@5 validate -s ../infra-integrador-2026/modulos/schema.json -d docs/contratos/modulo-financeiro.json
npx --yes ajv-cli@5 validate -s ../infra-integrador-2026/permissoes/schema.json -d docs/contratos/permissoes-financeiro.yaml
```

O redocly deixa um aviso (`no-ambiguous-paths`) entre `/comissoes/{id}/cancelar` e
`/comissoes/regras/{id}`: não quebra a validação, e as rotas funcionam porque `{id}` é sempre um UUID.

## O contrato não sai do lugar sozinho

`ContratoOpenApiTest` (no `mvn verify`) compara as rotas do código com as de `financeiro.yaml` e
falha se faltar alguma de um lado ou do outro. A permissão de cada rota vem do próprio
`@PreAuthorize` (o springdoc publica em `x-permissao`), e o OpenAPI gerado fica em
`target/openapi-gerado.json` para conferência. Rota nova = documentar aqui no mesmo commit.

## Mudanças no `docker-compose.yml` do infra

No serviço `financeiro`, acrescentar:

```yaml
      FINANCEIRO_CHAVE_CRIPTOGRAFIA: ${FINANCEIRO_CHAVE_CRIPTOGRAFIA}   # openssl rand -base64 32 (obrigatória)
      PORTAL_URL_BASE: ${PLATAFORMA_URL:-http://localhost:8080}/modulos/financeiro/portal
```

e no `.env` do infra (e no `.env.example`, sem o valor) a variável `FINANCEIRO_CHAVE_CRIPTOGRAFIA`.

**Atenção:** sem a chave, a API do Financeiro **não sobe** fora do desenvolvimento. Isso é de
propósito, porque os segredos dos webhooks de saída ficam cifrados com ela. Só
`FINANCEIRO_AMBIENTE=desenvolvimento` aceita a chave fixa de desenvolvimento. Trocar a chave depois
invalida os segredos já cadastrados (é preciso gerar segredos novos na tela de Webhooks).

`MANAGEMENT_PORT` (actuator, padrão 9085) não pode ser igual à porta da API: a aplicação recusa
subir, porque o actuator não tem autenticação e só pode ficar na rede interna. Não publique a 9085
no gateway.

Nada muda no gateway: o portal do cliente usa `/public/financeiro/portal`, que já está sob
`/public/**`, o mesmo prefixo sem token do webhook. O link que o cliente recebe é
`<PORTAL_URL_BASE>#<token>`: o token fica depois do `#` (o navegador não o manda a nenhum servidor)
e vai para a API só no cabeçalho `X-Portal-Token`.

## Ordem sugerida do pull request no infra

1. Copiar os seis arquivos da tabela.
2. Acrescentar as variáveis no `docker-compose.yml` e no `.env.example`.
3. Rodar as quatro validações acima (o workflow `Validar` roda as mesmas).
4. Avisar no grupo: o identity precisa recarregar o catálogo de permissões e os modelos de e-mail
   (ele lê as pastas ao subir), e quem consome eventos do Financeiro ganha três tipos novos, todos
   opcionais.
