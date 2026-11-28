package br.com.erp.financeiro.seguranca;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** IP do cliente: o X-Forwarded-For só vale quando a conexão vem de um proxy da rede interna. */
class ProxiesConfiaveisTest {

  @Test
  void conexaoDiretaIgnoraOCabecalho() {
    assertThat(ProxiesConfiaveis.ipDoCliente("200.10.20.30", "1.2.3.4")).isEqualTo("200.10.20.30");
  }

  @Test
  void peloGatewayValeOIpQueEleViu() {
    assertThat(ProxiesConfiaveis.ipDoCliente("172.18.0.5", "200.10.20.30")).isEqualTo("200.10.20.30");
  }

  /** O cliente escreveu "1.2.3.4" à esquerda; o gateway acrescentou o IP real à direita. */
  @Test
  void valorForjadoPeloClienteNaoVale() {
    assertThat(ProxiesConfiaveis.ipDoCliente("172.18.0.5", "1.2.3.4, 200.10.20.30")).isEqualTo("200.10.20.30");
  }

  @Test
  void lixoNoCabecalhoNaoViraIp() {
    assertThat(ProxiesConfiaveis.ipDoCliente("172.18.0.5", "exemplo.com.br")).isEqualTo("exemplo.com.br");
    assertThat(ProxiesConfiaveis.confiavel("localhost")).isFalse();
  }
}
