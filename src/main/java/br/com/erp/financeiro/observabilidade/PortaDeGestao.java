package br.com.erp.financeiro.observabilidade;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * O actuator (health, métricas, Prometheus) é liberado sem token porque fica numa porta só da rede
 * interna (§98). Se MANAGEMENT_PORT ficar vazia ou igual à porta da API, ele passaria pelo gateway e
 * ficaria público; nesse caso a aplicação não sobe.
 */
@Component
public class PortaDeGestao {

  public PortaDeGestao(@Value("${server.port:8080}") String api, @Value("${management.server.port:}") String gestao) {
    if (gestao == null || gestao.isBlank() || gestao.trim().equals(api.trim())) {
      throw new IllegalStateException("MANAGEMENT_PORT (" + gestao + ") deve ser diferente da porta da API (" + api
          + "): o actuator não tem autenticação e só pode ficar na rede interna.");
    }
  }
}
