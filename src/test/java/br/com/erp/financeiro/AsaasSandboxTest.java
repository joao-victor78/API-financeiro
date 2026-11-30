package br.com.erp.financeiro;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import br.com.erp.financeiro.plataforma.ContatosDaEmpresa;
import com.fasterxml.jackson.databind.JsonNode;
import com.jayway.jsonpath.JsonPath;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mockito.Mockito;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Adaptador Asaas contra o sandbox de verdade (§28): fora do `mvn verify` normal e da CI, porque
 * depende de rede e de uma conta. Roda só com ASAAS_CHAVE_API no ambiente:
 *
 * <pre>
 * export ASAAS_CHAVE_API=$(grep '^ASAAS_CHAVE_API=' .env | cut -d= -f2-)
 * mvn test -Djacoco.skip=true -Dtest=AsaasSandboxTest
 * </pre>
 *
 * A conta do sandbox precisa de uma chave Pix cadastrada (Pix › Minhas chaves) para o QR Code.
 * O CRM é simulado: a empresa vai para o Asaas com um CPF de teste válido.
 */
@EnabledIfEnvironmentVariable(named = "ASAAS_CHAVE_API", matches = "\\$aact_.+")
class AsaasSandboxTest extends TesteBase {

  static final String URL = "https://api-sandbox.asaas.com/v3";
  static final String TOKEN = "token-de-teste-do-webhook-asaas";

  @DynamicPropertySource
  static void asaas(DynamicPropertyRegistry r) {
    r.add("financeiro.provedor.nome", () -> "asaas");
    r.add("financeiro.provedor.asaas.url", () -> URL);
    r.add("financeiro.provedor.asaas.chave-api", () -> System.getenv("ASAAS_CHAVE_API"));
    r.add("financeiro.provedor.asaas.token-webhook", () -> TOKEN);
  }

  @org.springframework.beans.factory.annotation.Autowired
  br.com.erp.financeiro.pagamentos.CancelamentosNoProvedor cancelamentos;

  @BeforeEach
  void empresaNoCrm() {
    Mockito.when(contatos.dados(Mockito.any(), Mockito.any()))
        .thenReturn(Optional.of(new ContatosDaEmpresa.DadosEmpresa("Empresa Teste do Financeiro", "24971563792", null)));
  }

  /**
   * DADO QUE o Asaas é o provedor
   * QUANDO o financeiro pede o PIX, o cliente paga e o Asaas chama o webhook
   * ENTÃO o QR Code vem do Asaas e a cobrança fica PAGA
   */
  @Test
  void pixPagoPeloWebhookBaixaACobranca() throws Exception {
    String cobranca = criarCobranca(UUID.randomUUID(), "37.90", hoje().plusDays(5));
    String r = mvc.perform(post("/api/financeiro/cobrancas/" + cobranca + "/pagamento/pix").with(admin()))
        .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
    String pix = JsonPath.read(r, "$.data.pixCopiaCola");
    String pagamento = JsonPath.read(r, "$.data.pagamentoId");
    assertThat(pix).startsWith("000201").contains("br.gov.bcb.pix");
    assertThat((String) JsonPath.read(r, "$.data.pixQrCode")).startsWith("data:image/png;base64,");

    // referência do Asaas: o módulo não a expõe na API, então vem do banco
    String referencia = jdbc.queryForObject("SELECT referencia_provedor FROM financeiro.pagamentos WHERE id = ?", String.class,
        UUID.fromString(pagamento));
    JsonNode pago = asaas("POST", "/sandbox/payment/" + referencia + "/confirm");
    assertThat(pago.path("status").asText()).isEqualTo("RECEIVED");

    // o webhook que o Asaas mandaria, com o corpo no formato dele
    String corpo = """
        {"id":"evt_%s","event":"PAYMENT_RECEIVED","payment":{"id":"%s","status":"RECEIVED","value":37.90,
         "externalReference":"%s|%s","paymentDate":"%s","clientPaymentDate":"%s"}}"""
        .formatted(UUID.randomUUID(), referencia, cobranca, pagamento, hoje(), hoje());
    mvc.perform(post("/public/financeiro/webhooks/asaas").header("asaas-access-token", "errado")
        .contentType(MediaType.APPLICATION_JSON).content(corpo)).andExpect(status().isUnauthorized());
    mvc.perform(post("/public/financeiro/webhooks/asaas").header("asaas-access-token", TOKEN)
        .contentType(MediaType.APPLICATION_JSON).content(corpo)).andExpect(status().isOk());

    mvc.perform(get("/api/financeiro/cobrancas/" + cobranca).with(admin()))
        .andExpect(jsonPath("$.data.status").value("PAGO"))
        .andExpect(jsonPath("$.data.valorPago").value(37.90));
  }

  /** Boleto com linha digitável e PDF do Asaas; cancelar a cobrança apaga o boleto lá. */
  @Test
  void boletoECancelamento() throws Exception {
    String cobranca = criarCobranca(UUID.randomUUID(), "120.00", hoje().plusDays(7));
    String r = mvc.perform(post("/api/financeiro/cobrancas/" + cobranca + "/pagamento/boleto").with(admin()))
        .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
    assertThat((String) JsonPath.read(r, "$.data.boletoLinhaDigitavel")).matches("\\d{47}");
    assertThat((String) JsonPath.read(r, "$.data.boletoUrl")).startsWith("https://sandbox.asaas.com/");
    String referencia = jdbc.queryForObject("SELECT referencia_provedor FROM financeiro.pagamentos WHERE id = ?", String.class,
        UUID.fromString(JsonPath.read(r, "$.data.pagamentoId")));

    // O Asaas não apaga um boleto nos primeiros segundos: a cobrança cancela aqui e o boleto vai para a
    // fila de nova tentativa, em vez de ficar pagável lá.
    mvc.perform(delete("/api/financeiro/cobrancas/" + cobranca).with(admin())).andExpect(status().isOk());
    if (!asaas("GET", "/payments/" + referencia).path("deleted").asBoolean()) {
      assertThat(jdbc.queryForObject("SELECT count(*) FROM financeiro.cancelamentos_provedor WHERE referencia = ? AND status = 'PENDENTE'",
          Integer.class, referencia)).isEqualTo(1);
      Thread.sleep(6_000);
      jdbc.update("UPDATE financeiro.cancelamentos_provedor SET proxima_tentativa = now() WHERE referencia = ?", referencia);
      assertThat(cancelamentos.tentarPendentes()).isEqualTo(1);
    }
    assertThat(asaas("GET", "/payments/" + referencia).path("deleted").asBoolean()).isTrue();
  }

  /** Cartão: o link é a fatura do Asaas, onde o cliente digita o cartão (nada de cartão passa pelo módulo). */
  @Test
  void linkDeCartao() throws Exception {
    String cobranca = criarCobranca(UUID.randomUUID(), "89.90", hoje().plusDays(3));
    mvc.perform(post("/api/financeiro/cobrancas/" + cobranca + "/pagamento/cartao").with(admin()))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.data.linkPagamentoCartao").value(org.hamcrest.Matchers.startsWith("https://sandbox.asaas.com/i/")));
  }

  private JsonNode asaas(String metodo, String caminho) throws Exception {
    HttpResponse<String> r = HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create(URL + caminho))
        .header("access_token", System.getenv("ASAAS_CHAVE_API")).header("User-Agent", "financeiro-testes/1.0")
        .method(metodo, HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
    return mapper.readTree(r.body());
  }
}
