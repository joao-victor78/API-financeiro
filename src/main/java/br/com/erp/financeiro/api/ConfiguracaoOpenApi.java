package br.com.erp.financeiro.api;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Swagger UI em /api/financeiro/docs, gerado do código. O contrato oficial, revisado pelo Grupo 2, é
 * infra-integrador-2026/contratos/financeiro.yaml (RNF-07): a resposta real tem de ser igual a ele.
 */
@Configuration
public class ConfiguracaoOpenApi {

  @Bean
  OpenAPI documentacao() {
    return new OpenAPI()
        .info(new Info().title("Financeiro — Módulo (Grupo 8)").version("1.0.0")
            .description("Contas a receber e a pagar, recorrência, pagamentos, webhook, régua, inadimplência, MRR, "
                + "busca, status financeiro, exportação e auditoria. EOR v1.0 · Contrato de Integração."))
        .components(new Components().addSecuritySchemes("bearerJwt",
            new SecurityScheme().type(SecurityScheme.Type.HTTP).scheme("bearer").bearerFormat("JWT")))
        .addSecurityItem(new SecurityRequirement().addList("bearerJwt"));
  }

  /**
   * Publica a permissão de cada rota a partir do próprio @PreAuthorize (x-permissao e "Exige ..." na
   * descrição), para a documentação nunca divergir do que o código cobra. Rotas /public/** saem sem
   * segurança: o webhook é validado pela assinatura e o portal pelo token do link.
   */
  @Bean
  org.springdoc.core.customizers.OperationCustomizer permissaoDaRota() {
    return (operacao, metodo) -> {
      org.springframework.security.access.prepost.PreAuthorize regra =
          org.springframework.core.annotation.AnnotatedElementUtils.findMergedAnnotation(metodo.getMethod(),
              org.springframework.security.access.prepost.PreAuthorize.class);
      if (regra != null) {
        java.util.List<String> perms = br.com.erp.financeiro.seguranca.PermissaoAntesDoCorpo.exigidas(regra.value());
        if (!perms.isEmpty()) {
          operacao.addExtension("x-permissao", perms.size() == 1 ? perms.get(0) : perms);
          String exige = "Exige " + String.join(" e ", perms.stream().map(x -> "`" + x + "`").toList()) + ".";
          operacao.setDescription(operacao.getDescription() == null ? exige : exige + " " + operacao.getDescription());
        }
      }
      org.springframework.web.bind.annotation.RequestMapping base = metodo.getBeanType()
          .getAnnotation(org.springframework.web.bind.annotation.RequestMapping.class);
      if (base != null && java.util.Arrays.stream(base.value()).anyMatch(v -> v.startsWith("/public/"))
          || java.util.Arrays.stream(caminhos(metodo)).anyMatch(v -> v.startsWith("/public/"))) {
        operacao.setSecurity(java.util.List.of());
      }
      return operacao;
    };
  }

  private static String[] caminhos(org.springframework.web.method.HandlerMethod metodo) {
    org.springframework.web.bind.annotation.RequestMapping m = org.springframework.core.annotation.AnnotatedElementUtils
        .findMergedAnnotation(metodo.getMethod(), org.springframework.web.bind.annotation.RequestMapping.class);
    return m == null ? new String[0] : m.path();
  }
}
