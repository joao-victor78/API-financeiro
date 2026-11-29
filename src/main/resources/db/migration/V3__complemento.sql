-- Complemento da V2: pendências da matriz de conformidade com o Prompt Mestre.
-- Só acrescenta colunas opcionais e tabelas; nada da V1/V2 muda de significado.

-- ================================================================== pagamento acima do saldo
-- O provedor confirmou mais do que a cobrança devia (cliente pagou duas vezes, valor digitado errado).
-- O dinheiro entrou, então o pagamento guarda o valor inteiro; a cobrança recebe só até o saldo e a
-- diferença fica aqui para o financeiro devolver ou usar como crédito.
ALTER TABLE financeiro.pagamentos
  ADD COLUMN valor_excedente numeric(15,2) CHECK (valor_excedente > 0);

CREATE INDEX idx_pagamentos_excedente ON financeiro.pagamentos (tenant_id) WHERE valor_excedente IS NOT NULL;

-- ================================================================== expiração de PIX e boleto
CREATE INDEX idx_pagamentos_expiracao ON financeiro.pagamentos (expira_em)
  WHERE status IN ('PENDENTE','PROCESSANDO') AND expira_em IS NOT NULL;

-- ================================================================== portal do cliente (§46)
-- Link de acesso por empresa, sem login: o cliente vê as cobranças, gera PIX e baixa o boleto.
-- Guarda só o SHA-256 do token (o token sai uma única vez, no link). Expira e pode ser revogado.
CREATE TABLE financeiro.portal_acessos (
  id                uuid PRIMARY KEY,
  tenant_id         uuid NOT NULL,
  empresa_id        uuid NOT NULL,
  token_hash        char(64) NOT NULL,
  expira_em         timestamptz NOT NULL,
  revogado_em       timestamptz,
  ultimo_acesso_em  timestamptz,
  acessos           integer NOT NULL DEFAULT 0 CHECK (acessos >= 0),
  enviado_para      varchar(254),
  created_at        timestamptz NOT NULL,
  updated_at        timestamptz NOT NULL,
  deleted_at        timestamptz,
  created_by        uuid,
  updated_by        uuid
);
CREATE UNIQUE INDEX ux_portal_token ON financeiro.portal_acessos (token_hash);
CREATE INDEX idx_portal_empresa ON financeiro.portal_acessos (tenant_id, empresa_id, created_at DESC) WHERE deleted_at IS NULL;
