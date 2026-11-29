package br.com.erp.financeiro.webhooks.saida;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import br.com.erp.financeiro.api.ApiException;
import java.net.InetAddress;
import org.junit.jupiter.api.Test;

/** SSRF (§84): destinos internos recusados, e a entrega usa o IP conferido na validação. */
class DestinoSeguroTest {

  private final DestinoSeguro destinos = new DestinoSeguro(false, false);

  @Test
  void faixasInternasSaoRecusadas() throws Exception {
    for (String ip : new String[] {"127.0.0.1", "10.1.2.3", "172.16.0.1", "192.168.1.1", "169.254.169.254", "100.64.0.1",
        "100.127.255.254", "0.0.0.0", "198.18.0.1", "::1", "fd00::1", "::ffff:127.0.0.1"}) {
      assertThat(DestinoSeguro.interno(InetAddress.getByName(ip))).as(ip).isTrue();
    }
    for (String ip : new String[] {"8.8.8.8", "100.128.0.1", "200.160.2.3", "2001:4860:4860::8888"}) {
      assertThat(DestinoSeguro.interno(InetAddress.getByName(ip))).as(ip).isFalse();
    }
  }

  @Test
  void recusaHttpCredenciaisEIpInterno() {
    assertThatThrownBy(() -> destinos.validar("http://8.8.8.8/x")).isInstanceOf(ApiException.class);
    assertThatThrownBy(() -> destinos.validar("https://user:senha@8.8.8.8/x")).isInstanceOf(ApiException.class);
    assertThatThrownBy(() -> destinos.validar("https://169.254.169.254/latest/meta-data")).isInstanceOf(ApiException.class);
  }

  @Test
  void devolveOIpConferidoParaAEntrega() {
    DestinoSeguro.Destino d = destinos.validar("https://8.8.8.8:8443/webhook?x=1");
    assertThat(d.endereco().getHostAddress()).isEqualTo("8.8.8.8");
    assertThat(d.porta()).isEqualTo(8443);
  }
}
