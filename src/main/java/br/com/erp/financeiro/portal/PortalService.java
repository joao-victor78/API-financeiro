package br.com.erp.financeiro.portal;

import br.com.erp.financeiro.api.ApiException;
import br.com.erp.financeiro.auditoria.AuditoriaService;
import br.com.erp.financeiro.cobrancas.Cobranca;
import br.com.erp.financeiro.cobrancas.CobrancaRepository;
import br.com.erp.financeiro.cobrancas.MeioPagamento;
import br.com.erp.financeiro.cobrancas.StatusCobranca;
import br.com.erp.financeiro.comum.Relogio;
import br.com.erp.financeiro.comum.Tenant;
import br.com.erp.financeiro.eventos.PedidosPlataforma;
import br.com.erp.financeiro.pagamentos.Pagamento;
import br.com.erp.financeiro.pagamentos.PagamentoService;
import br.com.erp.financeiro.plataforma.ContatosDaEmpresa;
import br.com.erp.financeiro.tenant.TenantContexto;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Portal do cliente (§46): o financeiro gera um link por empresa (com prazo e revogável) e o cliente,
 * sem login na plataforma, vê as próprias cobranças, gera o PIX e baixa o boleto.
 *
 * <p>O token tem 256 bits aleatórios e só o SHA-256 fica no banco. Ele vai depois do "#" do link (o
 * navegador não o envia a servidores nem o grava em log de acesso) e chega à API no cabeçalho
 * X-Portal-Token. O tenant e a empresa vêm do token, nunca da requisição (RN-26). Link inválido,
 * expirado ou revogado respondem igual, para não revelar qual é o caso.
 */
@Service
public class PortalService {

  public static final int DIAS_PADRAO = 30;
  public static final int DIAS_MAXIMO = 90;
  static final String ENTIDADE = "portal_acesso";

  /** Token ausente, inválido, expirado ou revogado: 401, sempre a mesma mensagem. */
  public static class AcessoNegado extends RuntimeException {
    public AcessoNegado() {
      super("Link do portal inválido ou expirado. Peça um novo link ao financeiro.");
    }
  }

  public record Acesso(UUID tenant, UUID acessoId, UUID empresaId, OffsetDateTime expiraEm) {}

  public record AcessoCriado(PortalAcesso acesso, String link, boolean emailEnviado) {}

  private final PortalAcessoRepository acessos;
  private final CobrancaRepository cobrancas;
  private final PagamentoService pagamentos;
  private final ContatosDaEmpresa contatos;
  private final PedidosPlataforma plataforma;
  private final AuditoriaService auditoria;
  private final JdbcTemplate jdbc;
  private final TransactionTemplate transacao;
  private final Relogio relogio;
  private final String urlBase;
  private final SecureRandom aleatorio = new SecureRandom();

  public PortalService(PortalAcessoRepository acessos, CobrancaRepository cobrancas, PagamentoService pagamentos,
      ContatosDaEmpresa contatos, PedidosPlataforma plataforma, AuditoriaService auditoria, JdbcTemplate jdbc,
      TransactionTemplate transacao, Relogio relogio,
      @Value("${financeiro.portal.url-base:http://localhost:3005/modulos/financeiro/portal}") String urlBase) {
    this.acessos = acessos;
    this.cobrancas = cobrancas;
    this.pagamentos = pagamentos;
    this.contatos = contatos;
    this.plataforma = plataforma;
    this.auditoria = auditoria;
    this.jdbc = jdbc;
    this.transacao = transacao;
    this.relogio = relogio;
    this.urlBase = urlBase.replaceAll("/+$", "");
  }

  // ------------------------------------------------------------------ administração (usuário interno)

  @Transactional
  public AcessoCriado criar(UUID empresaId, Integer dias, boolean enviarEmail) {
    int validade = dias == null ? DIAS_PADRAO : dias;
    if (validade < 1 || validade > DIAS_MAXIMO) {
      throw ApiException.campo("diasValidade", "VALIDADE_INVALIDA", "Entre 1 e " + DIAS_MAXIMO + " dias.");
    }
    byte[] bruto = new byte[32];
    aleatorio.nextBytes(bruto);
    String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bruto);
    PortalAcesso a = new PortalAcesso(empresaId, hash(token), relogio.agoraUtc().plusDays(validade));
    String link = urlBase + "#" + token;
    boolean enviado = false;
    if (enviarEmail) {
      Optional<String> para = contatos.email(TenantContexto.exigir(), empresaId);
      if (para.isPresent()) {
        Map<String, String> variaveis = new LinkedHashMap<>();
        variaveis.put("link", link);
        variaveis.put("validade", a.getExpiraEm().atZoneSameInstant(Relogio.BRASILIA).format(DateTimeFormatter.ofPattern("dd/MM/yyyy")));
        plataforma.email(para.get(), "financeiro.portal-acesso", variaveis); // emails/financeiro/portal-acesso.txt do infra
        a.registrarEnvio(para.get());
        enviado = true;
      }
    }
    acessos.save(a);
    auditoria.registrar("CRIAR", ENTIDADE, a.getId(), null, a.instantaneo()); // o token nunca vai para a auditoria
    return new AcessoCriado(a, link, enviado);
  }

  @Transactional(readOnly = true)
  public List<PortalAcesso> daEmpresa(UUID empresaId) {
    return acessos.daEmpresa(empresaId);
  }

  @Transactional
  public PortalAcesso revogar(UUID id) {
    PortalAcesso a = Tenant.ativoDoTenant(acessos.findById(id), "Acesso ao portal");
    Map<String, Object> antes = a.instantaneo();
    a.revogar(relogio.agoraUtc());
    auditoria.registrar("REVOGAR", ENTIDADE, a.getId(), antes, a.instantaneo());
    return a;
  }

  // ------------------------------------------------------------------ portal (cliente, sem login)

  /** Resolve o token e roda a ação no tenant dele, numa transação. */
  public <T> T noPortal(String token, Function<Acesso, T> acao) {
    if (token == null || token.isBlank() || token.length() > 100) throw new AcessoNegado();
    // Única leitura sem tenant: de quem é o token (como o webhook faz com a cobrança, RN-26).
    List<Map<String, Object>> l = jdbc.queryForList("""
        SELECT id, tenant_id, empresa_id, expira_em FROM financeiro.portal_acessos
         WHERE token_hash = ? AND deleted_at IS NULL AND revogado_em IS NULL AND expira_em > ?""",
        hash(token.trim()), Timestamp.from(relogio.agora()));
    if (l.isEmpty()) throw new AcessoNegado();
    Map<String, Object> r = l.get(0);
    UUID tenant = (UUID) r.get("tenant_id");
    Acesso acesso = new Acesso(tenant, (UUID) r.get("id"), (UUID) r.get("empresa_id"),
        ((Timestamp) r.get("expira_em")).toInstant().atOffset(java.time.ZoneOffset.UTC));
    return TenantContexto.calcular(tenant, () -> transacao.execute(st -> {
      jdbc.update("UPDATE financeiro.portal_acessos SET acessos = acessos + 1, ultimo_acesso_em = ? WHERE id = ?",
          Timestamp.from(relogio.agora()), acesso.acessoId());
      return acao.apply(acesso);
    }));
  }

  /** Em aberto (todas) e pagas dos últimos 12 meses, até 100, da empresa do link. */
  public List<Cobranca> cobrancasDoCliente(Acesso a) {
    String desde = br.com.erp.financeiro.comum.Competencia.de(relogio.mesAtual().minusMonths(12));
    Specification<Cobranca> s = (r, q, cb) -> cb.and(cb.isNull(r.get("deletedAt")), cb.equal(r.get("empresaId"), a.empresaId()),
        cb.or(r.get("status").in(StatusCobranca.EM_ABERTO),
            cb.and(cb.equal(r.get("status"), StatusCobranca.PAGO), cb.greaterThanOrEqualTo(r.get("competencia"), desde))));
    return cobrancas.findAll(s, PageRequest.of(0, 100, Sort.by("dataVencimento").descending().and(Sort.by("id")))).getContent();
  }

  public List<Pagamento> pendentesDa(Cobranca c) {
    OffsetDateTime agora = relogio.agoraUtc();
    return pagamentos.daCobranca(c.getId()).stream()
        .filter(p -> p.pendente() && (p.getExpiraEm() == null || p.getExpiraEm().isAfter(agora))).toList();
  }

  /**
   * PIX ou boleto da cobrança. Reaproveita o pedido pendente e ainda válido do mesmo meio (o cliente
   * pode abrir o portal várias vezes sem gerar um PIX novo a cada clique).
   */
  public Pagamento pagar(Acesso a, UUID cobrancaId, MeioPagamento meio) {
    Cobranca c = cobrancas.findById(cobrancaId)
        .filter(x -> x.getDeletedAt() == null && x.getEmpresaId().equals(a.empresaId()))
        .orElseThrow(() -> ApiException.naoEncontrado("Cobrança")); // de outra empresa: 404, nunca 403
    Optional<Pagamento> existente = pendentesDa(c).stream().filter(p -> p.getMeio() == meio).findFirst();
    if (existente.isPresent()) return existente.get();
    return pagamentos.solicitar(c.getId(), meio);
  }

  static String hash(String token) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }
}
