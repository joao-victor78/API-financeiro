package br.com.erp.financeiro.portal;

import br.com.erp.financeiro.api.Resposta;
import br.com.erp.financeiro.cobrancas.Cobranca;
import br.com.erp.financeiro.cobrancas.MeioPagamento;
import br.com.erp.financeiro.cobrancas.StatusCobranca;
import br.com.erp.financeiro.comum.Competencia;
import br.com.erp.financeiro.comum.Relogio;
import br.com.erp.financeiro.pagamentos.Pagamento;
import br.com.erp.financeiro.pagamentos.PagamentoSaida;
import br.com.erp.financeiro.pagamentos.StatusPagamento;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Portal do cliente (§46), sem login: o link gerado pelo financeiro dá acesso às cobranças da
 * empresa. Token no cabeçalho X-Portal-Token. Limite por IP como o webhook (/public/**, 429).
 * Só o que o cliente precisa ver: nada de auditoria, comissão, custo ou observação interna.
 */
@Tag(name = "portal")
@RestController
@RequestMapping("/public/financeiro/portal")
public class PortalPublicoController {

  public static final String CABECALHO = "X-Portal-Token";

  public record PagamentoDoCliente(UUID pagamentoId, MeioPagamento meio, StatusPagamento status, BigDecimal valor,
      String pixCopiaCola, String pixQrCode, String boletoUrl, String boletoLinhaDigitavel, String linkPagamento,
      OffsetDateTime expiraEm) {

    static PagamentoDoCliente de(Pagamento p) {
      PagamentoSaida s = PagamentoSaida.de(p);
      return new PagamentoDoCliente(s.pagamentoId(), s.meio(), s.status(), s.valor(), s.pixCopiaCola(), s.pixQrCode(),
          s.boletoUrl(), s.boletoLinhaDigitavel(), s.linkPagamentoCartao(), s.expiraEm());
    }
  }

  public record CobrancaDoCliente(UUID id, String descricao, LocalDate competencia, LocalDate vencimento, BigDecimal valor,
      BigDecimal valorPago, BigDecimal saldo, StatusCobranca status, long diasAtraso, boolean pagavel,
      List<PagamentoDoCliente> pagamentosPendentes) {}

  public record Portal(UUID empresaId, OffsetDateTime acessoExpiraEm, BigDecimal totalEmAberto, List<CobrancaDoCliente> cobrancas) {}

  private final PortalService portal;
  private final Relogio relogio;

  public PortalPublicoController(PortalService portal, Relogio relogio) {
    this.portal = portal;
    this.relogio = relogio;
  }

  @Operation(summary = "Cobranças da empresa do link (em aberto e pagas dos últimos 12 meses)")
  @GetMapping
  public Resposta<Portal> ver(@RequestHeader(name = CABECALHO, required = false) String token) {
    return Resposta.ok(portal.noPortal(token, a -> {
      LocalDate hoje = relogio.hoje();
      List<CobrancaDoCliente> lista = portal.cobrancasDoCliente(a).stream().map(c -> paraCliente(c, hoje)).toList();
      BigDecimal aberto = lista.stream().filter(CobrancaDoCliente::pagavel).map(CobrancaDoCliente::saldo)
          .reduce(BigDecimal.ZERO, BigDecimal::add);
      return new Portal(a.empresaId(), a.expiraEm(), aberto, lista);
    }));
  }

  @Operation(summary = "Gerar (ou reabrir) o PIX de uma cobrança")
  @PostMapping("/cobrancas/{id}/pix")
  public Resposta<PagamentoDoCliente> pix(@RequestHeader(name = CABECALHO, required = false) String token, @PathVariable UUID id) {
    return Resposta.ok(portal.noPortal(token, a -> PagamentoDoCliente.de(portal.pagar(a, id, MeioPagamento.PIX))));
  }

  @Operation(summary = "Gerar (ou reabrir) o boleto de uma cobrança")
  @PostMapping("/cobrancas/{id}/boleto")
  public Resposta<PagamentoDoCliente> boleto(@RequestHeader(name = CABECALHO, required = false) String token, @PathVariable UUID id) {
    return Resposta.ok(portal.noPortal(token, a -> PagamentoDoCliente.de(portal.pagar(a, id, MeioPagamento.BOLETO))));
  }

  @ExceptionHandler(PortalService.AcessoNegado.class)
  ResponseEntity<Resposta<Void>> negado(PortalService.AcessoNegado e) {
    return ResponseEntity.status(401).body(Resposta.falha(e.getMessage()));
  }

  private CobrancaDoCliente paraCliente(Cobranca c, LocalDate hoje) {
    boolean pagavel = StatusCobranca.PAGAVEIS.contains(c.getStatus()) && c.saldo().signum() > 0;
    List<PagamentoDoCliente> pendentes = pagavel ? portal.pendentesDa(c).stream().map(PagamentoDoCliente::de).toList() : List.of();
    return new CobrancaDoCliente(c.getId(), c.getDescricao(), Competencia.primeiroDia(c.getCompetencia()), c.getDataVencimento(),
        c.totalDevido(), c.getValorPago(), c.saldo(), c.getStatus(), pagavel ? c.diasAtraso(hoje) : 0, pagavel, pendentes);
  }
}
