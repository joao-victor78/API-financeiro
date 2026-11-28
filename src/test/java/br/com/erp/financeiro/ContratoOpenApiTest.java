package br.com.erp.financeiro;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

/**
 * RNF-07: toda rota do código está no contrato (docs/contratos/financeiro.yaml, cópia do que vai para
 * infra-integrador-2026/contratos) e toda rota do contrato existe no código. Sem isto, uma rota nova
 * sem documentação passaria despercebida até o checklist de conformidade.
 *
 * <p>Também grava o OpenAPI gerado pelo springdoc em target/openapi-gerado.json, para conferência.
 */
class ContratoOpenApiTest extends TesteBase {

  static final Path CONTRATO = Path.of("docs/contratos/financeiro.yaml");
  static final Set<String> METODOS = Set.of("get", "post", "put", "patch", "delete");
  /** Rotas que só existem com uma configuração que os testes não ligam (PROVEDOR_PAGAMENTO=asaas). */
  static final Set<String> CONDICIONAIS = Set.of("POST /public/financeiro/webhooks/asaas");

  @Test
  void rotasDoCodigoEDoContratoSaoAsMesmas() throws Exception {
    String json = mvc.perform(get("/api/financeiro/docs-json")).andExpect(status().isOk())
        .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    Files.createDirectories(Path.of("target"));
    Files.writeString(Path.of("target/openapi-gerado.json"), json);

    Set<String> codigo = new TreeSet<>();
    JsonNode paths = mapper.readTree(json).path("paths");
    paths.fieldNames().forEachRemaining(p -> paths.path(p).fieldNames().forEachRemaining(m -> {
      if (METODOS.contains(m)) codigo.add(m.toUpperCase() + " " + p);
    }));

    Set<String> contrato = new TreeSet<>();
    try (InputStream in = Files.newInputStream(CONTRATO)) {
      Map<String, Object> doc = new Yaml().load(in);
      @SuppressWarnings("unchecked")
      Map<String, Map<String, Object>> caminhos = (Map<String, Map<String, Object>>) doc.get("paths");
      caminhos.forEach((p, ops) -> ops.keySet().forEach(m -> {
        if (METODOS.contains(m)) contrato.add(m.toUpperCase() + " " + p);
      }));
    }

    Set<String> semContrato = new TreeSet<>(codigo);
    semContrato.removeAll(contrato);
    Set<String> semCodigo = new TreeSet<>(contrato);
    semCodigo.removeAll(codigo);
    semCodigo.removeAll(CONDICIONAIS);
    assertThat(semContrato).as("rotas do código que faltam no contrato").isEmpty();
    assertThat(semCodigo).as("rotas do contrato que não existem no código").isEmpty();
  }
}
