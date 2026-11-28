package br.com.erp.financeiro.pagamentos;

import br.com.erp.financeiro.auditoria.AuditoriaService;
import br.com.erp.financeiro.comum.Relogio;
import br.com.erp.financeiro.pagamentos.provedor.ProvedorPagamento;
import br.com.erp.financeiro.tenant.TenantContexto;
import java.sql.Timestamp;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * PIX e boleto vencidos no provedor (§27, prazo em expira_em) passam a EXPIRADO e são cancelados no
 * provedor; a cobrança continua em aberto para um novo pedido. A cada 15 minutos, tenant a tenant.
 *
 * <p>Se o provedor ainda assim confirmar depois (o cliente pagou no limite), o webhook acha o pagamento
 * pelo id e registra o dinheiro do mesmo jeito: expirar nunca perde um recebimento.
 */
@Component
public class ExpiracaoJob {

  private static final Logger log = LoggerFactory.getLogger(ExpiracaoJob.class);

  private final JdbcTemplate jdbc;
  private final PagamentoRepository pagamentos;
  private final ProvedorPagamento provedor;
  private final AuditoriaService auditoria;
  private final TransactionTemplate transacao;
  private final Relogio relogio;
  private final boolean ativo;

  public ExpiracaoJob(JdbcTemplate jdbc, PagamentoRepository pagamentos, ProvedorPagamento provedor, AuditoriaService auditoria,
      TransactionTemplate transacao, Relogio relogio, @Value("${financeiro.jobs.ativos:true}") boolean ativo) {
    this.jdbc = jdbc;
    this.pagamentos = pagamentos;
    this.provedor = provedor;
    this.auditoria = auditoria;
    this.transacao = transacao;
    this.relogio = relogio;
    this.ativo = ativo;
  }

  @Scheduled(fixedDelayString = "PT15M", initialDelayString = "PT1M")
  public void agendado() {
    if (ativo) executar();
  }

  /** @return quantos pagamentos expiraram, em todos os tenants */
  public int executar() {
    Timestamp agora = Timestamp.from(relogio.agora());
    List<Map<String, Object>> vencidos = jdbc.queryForList("""
        SELECT id, tenant_id FROM financeiro.pagamentos
         WHERE status IN ('PENDENTE','PROCESSANDO') AND expira_em IS NOT NULL AND expira_em < ?
         ORDER BY expira_em LIMIT 500""", agora);
    int total = 0;
    for (Map<String, Object> v : vencidos) {
      UUID id = (UUID) v.get("id");
      try {
        Boolean ok = TenantContexto.calcular((UUID) v.get("tenant_id"), () -> transacao.execute(st -> expirar(id)));
        if (Boolean.TRUE.equals(ok)) total++;
      } catch (RuntimeException e) {
        log.error("Não foi possível expirar o pagamento {}: {}", id, e.getMessage(), e);
      }
    }
    if (total > 0) log.info("{} pagamento(s) PIX/boleto expirado(s).", total);
    return total;
  }

  private boolean expirar(UUID id) {
    Pagamento p = pagamentos.findById(id).orElse(null);
    if (p == null || !p.pendente()) return false;
    Map<String, Object> antes = p.instantaneo();
    if (p.getReferenciaProvedor() != null) {
      try {
        provedor.cancelPayment(p.getReferenciaProvedor());
      } catch (RuntimeException e) {
        // O prazo já passou no provedor; falhar o cancelamento não impede marcar aqui.
        log.warn("Provedor não cancelou o pagamento expirado {}: {}", id, e.getMessage());
      }
    }
    p.expirar();
    auditoria.registrar("EXPIRAR", "pagamento", p.getId(), antes, p.instantaneo());
    return true;
  }
}
