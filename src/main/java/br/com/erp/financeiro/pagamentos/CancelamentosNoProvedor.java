package br.com.erp.financeiro.pagamentos;

import br.com.erp.financeiro.comum.Relogio;
import br.com.erp.financeiro.pagamentos.provedor.ProvedorPagamento;
import br.com.erp.financeiro.tenant.TenantContexto;
import java.sql.Timestamp;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Cancela um pedido no provedor e, se ele recusar na hora, guarda para tentar de novo. O Asaas, por
 * exemplo, não apaga um boleto nos primeiros segundos depois de criado. Sem a nova tentativa, a
 * cobrança ficaria cancelada aqui e ainda pagável na fatura do provedor.
 *
 * <p>Novas tentativas a cada minuto (1, 2, 4... até 60 min de espera), no máximo 20; depois, FALHOU e
 * um aviso no log para cancelar à mão no painel do provedor.
 */
@Component
public class CancelamentosNoProvedor {

  private static final Logger log = LoggerFactory.getLogger(CancelamentosNoProvedor.class);
  static final int MAX_TENTATIVAS = 20;

  private final ProvedorPagamento provedor;
  private final JdbcTemplate jdbc;
  private final Relogio relogio;
  private final boolean ativo;

  public CancelamentosNoProvedor(ProvedorPagamento provedor, JdbcTemplate jdbc, Relogio relogio,
      @Value("${financeiro.jobs.ativos:true}") boolean ativo) {
    this.provedor = provedor;
    this.jdbc = jdbc;
    this.relogio = relogio;
    this.ativo = ativo;
  }

  /** Tenta agora; se o provedor recusar, entra na fila (na transação de quem chamou). */
  public boolean cancelar(String referencia) {
    if (referencia == null) return true;
    boolean ok;
    String erro = null;
    try {
      ok = provedor.cancelPayment(referencia);
    } catch (RuntimeException e) {
      ok = false;
      erro = e.getMessage();
    }
    if (ok) return true;
    Timestamp agora = Timestamp.from(relogio.agora());
    jdbc.update("""
        INSERT INTO financeiro.cancelamentos_provedor
          (id, tenant_id, provedor, referencia, status, tentativas, ultimo_erro, criado_em, proxima_tentativa)
        VALUES (?, ?, ?, ?, 'PENDENTE', 1, ?, ?, ?)
        ON CONFLICT (provedor, referencia) DO NOTHING""",
        UUID.randomUUID(), TenantContexto.exigir(), provedor.nome(), referencia, limitar(erro), agora,
        Timestamp.from(relogio.agora().plus(Duration.ofMinutes(1))));
    log.info("Cancelamento de {} no provedor {} fica para nova tentativa.", referencia, provedor.nome());
    return false;
  }

  @Scheduled(fixedDelayString = "PT1M", initialDelayString = "PT1M")
  public void agendado() {
    if (ativo) tentarPendentes();
  }

  /** @return quantos foram cancelados agora */
  public int tentarPendentes() {
    List<Map<String, Object>> fila = jdbc.queryForList("""
        SELECT id, referencia, tentativas FROM financeiro.cancelamentos_provedor
         WHERE status = 'PENDENTE' AND provedor = ? AND proxima_tentativa <= ?
         ORDER BY proxima_tentativa LIMIT 100""", provedor.nome(), Timestamp.from(relogio.agora()));
    int feitos = 0;
    for (Map<String, Object> c : fila) {
      UUID id = (UUID) c.get("id");
      String ref = (String) c.get("referencia");
      int tentativas = ((Number) c.get("tentativas")).intValue() + 1;
      String erro = null;
      boolean ok;
      try {
        ok = provedor.cancelPayment(ref);
      } catch (RuntimeException e) {
        ok = false;
        erro = e.getMessage();
      }
      if (ok) {
        jdbc.update("UPDATE financeiro.cancelamentos_provedor SET status = 'FEITO', tentativas = ?, concluido_em = ? WHERE id = ?",
            tentativas, Timestamp.from(relogio.agora()), id);
        feitos++;
        continue;
      }
      boolean desistiu = tentativas >= MAX_TENTATIVAS;
      long espera = Math.min(60, 1L << Math.min(tentativas - 1, 6)); // 1, 2, 4, 8, 16, 32, 60 min
      jdbc.update("""
          UPDATE financeiro.cancelamentos_provedor SET status = ?, tentativas = ?, ultimo_erro = ?, proxima_tentativa = ?
           WHERE id = ?""", desistiu ? "FALHOU" : "PENDENTE", tentativas, limitar(erro),
          Timestamp.from(relogio.agora().plus(Duration.ofMinutes(espera))), id);
      if (desistiu) {
        log.error("Cancelamento de {} no provedor {} falhou {} vezes: cancele à mão no painel do provedor.",
            ref, provedor.nome(), tentativas);
      }
    }
    return feitos;
  }

  private static String limitar(String s) {
    return s == null || s.length() <= 500 ? s : s.substring(0, 500);
  }
}
