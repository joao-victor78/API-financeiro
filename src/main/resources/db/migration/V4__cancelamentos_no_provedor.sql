-- Cancelamentos que o provedor de pagamento recusou na hora (ex.: o Asaas não apaga um boleto nos
-- primeiros segundos, enquanto o registra no banco). Sem a nova tentativa, a cobrança ficaria cancelada
-- aqui e ainda pagável lá. Tabela técnica, como eventos_outbox: o job tenta de novo até conseguir.
CREATE TABLE financeiro.cancelamentos_provedor (
  id               uuid PRIMARY KEY,
  tenant_id        uuid NOT NULL,
  provedor         varchar(30) NOT NULL,
  referencia       varchar(100) NOT NULL,
  status           varchar(10) NOT NULL DEFAULT 'PENDENTE' CHECK (status IN ('PENDENTE','FEITO','FALHOU')),
  tentativas       integer NOT NULL DEFAULT 0,
  ultimo_erro      varchar(500),
  criado_em        timestamptz NOT NULL,
  proxima_tentativa timestamptz NOT NULL,
  concluido_em     timestamptz
);
CREATE UNIQUE INDEX ux_cancelamentos_provedor_ref ON financeiro.cancelamentos_provedor (provedor, referencia);
CREATE INDEX idx_cancelamentos_provedor_fila ON financeiro.cancelamentos_provedor (proxima_tentativa) WHERE status = 'PENDENTE';
