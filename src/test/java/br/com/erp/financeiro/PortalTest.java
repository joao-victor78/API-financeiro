package br.com.erp.financeiro;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

/** §46: portal do cliente por link, sem login. */
class PortalTest extends TesteBase {

  static final String PORTAL = "financeiro.portal.administrar";

  /**
   * DADO QUE o financeiro gerou o link do portal da empresa A
   * QUANDO o cliente abre o portal com o token
   * ENTÃO vê só as cobranças da empresa A, e o token não fica guardado nem na auditoria
   */
  @Test
  void clienteVeSoAsCobrancasDaPropriaEmpresa() throws Exception {
    UUID empresa = UUID.randomUUID();
    String minha = criarCobranca(empresa, "350.00", hoje().plusDays(10));
    String outra = criarCobranca(UUID.randomUUID(), "999.00", hoje().plusDays(10));
    String token = gerarLink(empresa);

    mvc.perform(get("/public/financeiro/portal").header("X-Portal-Token", token))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data.empresaId").value(empresa.toString()))
        .andExpect(jsonPath("$.data.cobrancas.length()").value(1))
        .andExpect(jsonPath("$.data.cobrancas[0].id").value(minha))
        .andExpect(jsonPath("$.data.totalEmAberto").value(350.00));

    // cobrança de outra empresa: 404, nunca 403
    mvc.perform(post("/public/financeiro/portal/cobrancas/" + outra + "/pix").header("X-Portal-Token", token))
        .andExpect(status().isNotFound());

    Integer comToken = jdbc.queryForObject("SELECT count(*) FROM financeiro.auditoria WHERE tenant_id = ? AND valor_novo::text LIKE ?",
        Integer.class, tenant, "%" + token + "%");
    assertThat(comToken).isZero();
  }

  /** O cliente gera o PIX; abrir de novo reaproveita o mesmo pedido em vez de criar outro. */
  @Test
  void pixDoPortalReaproveitaOPedidoPendente() throws Exception {
    UUID empresa = UUID.randomUUID();
    String cobranca = criarCobranca(empresa, "120.00", hoje().plusDays(3));
    String token = gerarLink(empresa);
    String r1 = mvc.perform(post("/public/financeiro/portal/cobrancas/" + cobranca + "/pix").header("X-Portal-Token", token))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data.meio").value("PIX"))
        .andExpect(jsonPath("$.data.pixCopiaCola").isNotEmpty())
        .andReturn().getResponse().getContentAsString();
    String r2 = mvc.perform(post("/public/financeiro/portal/cobrancas/" + cobranca + "/pix").header("X-Portal-Token", token))
        .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    assertThat((String) JsonPath.read(r2, "$.data.pagamentoId")).isEqualTo(JsonPath.read(r1, "$.data.pagamentoId"));

    mvc.perform(post("/public/financeiro/portal/cobrancas/" + cobranca + "/boleto").header("X-Portal-Token", token))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data.meio").value("BOLETO"))
        .andExpect(jsonPath("$.data.boletoLinhaDigitavel").isNotEmpty());
    mvc.perform(get("/public/financeiro/portal").header("X-Portal-Token", token))
        .andExpect(jsonPath("$.data.cobrancas[0].pagamentosPendentes.length()").value(2));
  }

  /** Sem token, token errado e link revogado respondem igual: 401. */
  @Test
  void linkInvalidoOuRevogadoResponde401() throws Exception {
    mvc.perform(get("/public/financeiro/portal")).andExpect(status().isUnauthorized());
    mvc.perform(get("/public/financeiro/portal").header("X-Portal-Token", "nao-existe")).andExpect(status().isUnauthorized());

    UUID empresa = UUID.randomUUID();
    String r = mvc.perform(post("/api/financeiro/portal/acessos").with(usuario(tenant, PORTAL)).contentType(MediaType.APPLICATION_JSON)
            .content("{\"empresaId\":\"%s\",\"enviarEmail\":false}".formatted(empresa)))
        .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
    String token = ((String) JsonPath.read(r, "$.data.link")).split("#")[1];
    String id = JsonPath.read(r, "$.data.id");
    mvc.perform(get("/public/financeiro/portal").header("X-Portal-Token", token)).andExpect(status().isOk());

    mvc.perform(delete("/api/financeiro/portal/acessos/" + id).with(usuario(tenant, PORTAL)))
        .andExpect(status().isOk()).andExpect(jsonPath("$.data.valido").value(false));
    mvc.perform(get("/public/financeiro/portal").header("X-Portal-Token", token)).andExpect(status().isUnauthorized());
    mvc.perform(get("/api/financeiro/portal/acessos?empresaId=" + empresa).with(usuario(tenant, PORTAL)))
        .andExpect(jsonPath("$.data[0].acessos").value(1))
        .andExpect(jsonPath("$.data[0].link").doesNotExist());
  }

  /** Gerar link exige a permissão; com e-mail do contato, o pedido de e-mail vai para o outbox. */
  @Test
  void gerarLinkExigePermissaoEEnviaEmail() throws Exception {
    mvc.perform(post("/api/financeiro/portal/acessos").with(usuario(tenant, VER)).contentType(MediaType.APPLICATION_JSON).content("{}"))
        .andExpect(status().isForbidden());
    mvc.perform(post("/api/financeiro/portal/acessos").with(usuario(tenant, PORTAL)).contentType(MediaType.APPLICATION_JSON)
            .content("{\"empresaId\":\"%s\"}".formatted(UUID.randomUUID())))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.data.emailEnviado").value(true))
        .andExpect(jsonPath("$.data.enviadoPara").value("financeiro@cliente.com.br"));
    assertThat(eventos("identity.email.enviar")).isEqualTo(1);
  }

  private String gerarLink(UUID empresa) throws Exception {
    String r = mvc.perform(post("/api/financeiro/portal/acessos").with(usuario(tenant, PORTAL)).contentType(MediaType.APPLICATION_JSON)
            .content("{\"empresaId\":\"%s\",\"enviarEmail\":false}".formatted(empresa)))
        .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
    return ((String) JsonPath.read(r, "$.data.link")).split("#")[1];
  }
}
