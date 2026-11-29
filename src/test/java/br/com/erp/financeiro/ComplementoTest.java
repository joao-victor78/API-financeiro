package br.com.erp.financeiro;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import br.com.erp.financeiro.pagamentos.ExpiracaoJob;
import br.com.erp.financeiro.pagamentos.provedor.ProvedorSimulado;
import com.jayway.jsonpath.JsonPath;
import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;

/** Complemento da V2: pendências da matriz (contas a pagar, excedente, expiração, ordenação, IP). */
class ComplementoTest extends TesteBase {

  static final String CP_VER = "financeiro.contapagar.ver";
  static final String CP_CRIAR = "financeiro.contapagar.criar";
  static final String CP_EDITAR = "financeiro.contapagar.editar";
  static final String CP_EXCLUIR = "financeiro.contapagar.excluir";
  static final String CP_APROVAR = "financeiro.contapagar.aprovar";

  @Autowired
  ProvedorSimulado provedor;

  @Autowired
  ExpiracaoJob expiracao;

  /**
   * DADO QUE uma conta a pagar foi aprovada
   * QUANDO alguém a edita
   * ENTÃO o valor muda e ela volta a PENDENTE, exigindo nova aprovação (RN-11)
   */
  @Test
  void editarContaAprovadaDesfazAprovacao() throws Exception {
    String id = lancarConta();
    mvc.perform(patch("/api/financeiro/contas-pagar/" + id + "/aprovar").with(usuario(tenant, CP_APROVAR))).andExpect(status().isOk());
    mvc.perform(put("/api/financeiro/contas-pagar/" + id).with(usuario(tenant, CP_EDITAR)).contentType(MediaType.APPLICATION_JSON)
            .content(corpoConta("1300.00")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data.valor").value(1300.00))
        .andExpect(jsonPath("$.data.status").value("PENDENTE"))
        .andExpect(jsonPath("$.data.aprovado").value(false))
        .andExpect(jsonPath("$.data.aprovadoPor").isEmpty());
  }

  @Test
  void editarSemPermissaoResponde403AntesDeLerOCorpo() throws Exception {
    String id = lancarConta();
    mvc.perform(put("/api/financeiro/contas-pagar/" + id).with(usuario(tenant, CP_CRIAR)).contentType(MediaType.APPLICATION_JSON)
            .content("{}"))
        .andExpect(status().isForbidden());
  }

  /** Cancelar é exclusão lógica; conta paga não cancela nem edita. */
  @Test
  void cancelarContaEContaPagaNaoCancela() throws Exception {
    String id = lancarConta();
    mvc.perform(delete("/api/financeiro/contas-pagar/" + id).with(usuario(tenant, CP_EXCLUIR))).andExpect(status().isOk());
    mvc.perform(get("/api/financeiro/contas-pagar/" + id).with(usuario(tenant, CP_VER))).andExpect(status().isNotFound());

    String paga = lancarConta();
    mvc.perform(patch("/api/financeiro/contas-pagar/" + paga + "/aprovar").with(usuario(tenant, CP_APROVAR))).andExpect(status().isOk());
    mvc.perform(post("/api/financeiro/contas-pagar/" + paga + "/pagamento").with(usuario(tenant, CP_CRIAR))
        .contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isOk());
    mvc.perform(delete("/api/financeiro/contas-pagar/" + paga).with(usuario(tenant, CP_EXCLUIR)))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.errors[0].codigo").value("CANCELAMENTO_NAO_PERMITIDO"));
    mvc.perform(put("/api/financeiro/contas-pagar/" + paga).with(usuario(tenant, CP_EDITAR)).contentType(MediaType.APPLICATION_JSON)
            .content(corpoConta("10.00")))
        .andExpect(status().isConflict());
  }

  /**
   * DADO QUE uma cobrança de R$ 100 está em aberto
   * QUANDO o provedor confirma R$ 150
   * ENTÃO a cobrança fica PAGA com valor pago de R$ 100 e o pagamento guarda R$ 50 de excedente
   */
  @Test
  void webhookAcimaDoSaldoGuardaExcedente() throws Exception {
    String cobranca = criarCobranca(UUID.randomUUID(), "100.00", hoje().plusDays(5));
    webhook("ev-" + UUID.randomUUID(), "pagamento.confirmado", cobranca, new BigDecimal("150.00")).andExpect(status().isOk());
    mvc.perform(get("/api/financeiro/cobrancas/" + cobranca).with(admin()))
        .andExpect(jsonPath("$.data.status").value("PAGO"))
        .andExpect(jsonPath("$.data.valorPago").value(100.00));
    mvc.perform(get("/api/financeiro/cobrancas/" + cobranca + "/pagamentos").with(admin()))
        .andExpect(jsonPath("$.data[0].valor").value(150.00))
        .andExpect(jsonPath("$.data[0].valorExcedente").value(50.00));

    // Estornar só o excedente não reabre a cobrança.
    webhook("ev-" + UUID.randomUUID(), "pagamento.estornado", cobranca, new BigDecimal("50.00")).andExpect(status().isOk());
    mvc.perform(get("/api/financeiro/cobrancas/" + cobranca).with(admin()))
        .andExpect(jsonPath("$.data.valorPago").value(100.00));
  }

  /** PIX com prazo vencido vira EXPIRADO; a cobrança segue em aberto para um novo pedido. */
  @Test
  void pixVencidoExpira() throws Exception {
    String cobranca = criarCobranca(UUID.randomUUID(), "80.00", hoje().plusDays(5));
    String r = mvc.perform(post("/api/financeiro/cobrancas/" + cobranca + "/pagamento/pix").with(admin()))
        .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
    String pagamento = JsonPath.read(r, "$.data.pagamentoId");
    jdbc.update("UPDATE financeiro.pagamentos SET expira_em = now() - interval '1 hour' WHERE id = ?", UUID.fromString(pagamento));

    assertThat(expiracao.executar()).isGreaterThanOrEqualTo(1);
    mvc.perform(get("/api/financeiro/pagamentos/" + pagamento).with(admin()))
        .andExpect(jsonPath("$.data.status").value("EXPIRADO"))
        .andExpect(jsonPath("$.data.pixQrCode").isEmpty());
    mvc.perform(get("/api/financeiro/cobrancas/" + cobranca).with(admin())).andExpect(jsonPath("$.data.status").value("ABERTO"));
    mvc.perform(post("/api/financeiro/cobrancas/" + cobranca + "/pagamento/pix").with(admin())).andExpect(status().isCreated());
  }

  @Test
  void ordenacaoInvalidaResponde400() throws Exception {
    mvc.perform(get("/api/financeiro/recorrencias?ordenar=valor,asc").with(usuario(tenant, "financeiro.recorrencia.ver")))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors[0].campo").value("ordenar"));
    mvc.perform(get("/api/financeiro/recorrencias?ordenar=proximaCompetencia,asc").with(usuario(tenant, "financeiro.recorrencia.ver")))
        .andExpect(status().isOk());
    mvc.perform(get("/api/financeiro/auditoria?ordenar=dataHora,asc").with(usuario(tenant, "financeiro.auditoria.ver")))
        .andExpect(status().isOk());
    mvc.perform(get("/api/financeiro/auditoria?ordenar=acao,asc").with(usuario(tenant, "financeiro.auditoria.ver")))
        .andExpect(status().isBadRequest());
  }

  private String lancarConta() throws Exception {
    String r = mvc.perform(post("/api/financeiro/contas-pagar").with(usuario(tenant, CP_CRIAR)).contentType(MediaType.APPLICATION_JSON)
            .content(corpoConta("1250.40")))
        .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
    return JsonPath.read(r, "$.data.id");
  }

  private String corpoConta(String valor) {
    return """
        {"fornecedorNome":"Distribuidora XYZ","categoria":"Infraestrutura",
         "competencia":"%s","vencimento":"%s","valor":%s}""".formatted(hoje().withDayOfMonth(1), hoje().plusDays(7), valor);
  }

  private org.springframework.test.web.servlet.ResultActions webhook(String evento, String tipo, String cobranca, BigDecimal valor)
      throws Exception {
    String assinatura = provedor.assinar(evento, tipo, UUID.fromString(cobranca), valor);
    return mvc.perform(post("/public/financeiro/webhooks/pagamento").contentType(MediaType.APPLICATION_JSON).content("""
        {"eventoId":"%s","assinatura":"%s","tipo":"%s","cobrancaId":"%s","valorPago":%s}"""
        .formatted(evento, assinatura, tipo, cobranca, valor.toPlainString())));
  }
}
