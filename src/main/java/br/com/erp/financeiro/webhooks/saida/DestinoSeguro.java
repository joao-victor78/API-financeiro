package br.com.erp.financeiro.webhooks.saida;

import br.com.erp.financeiro.api.ApiException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Validação da URL de destino contra SSRF (§84): só HTTPS (HTTP só se liberado por configuração, para
 * desenvolvimento) e nunca endereço de loopback, rede privada, CGNAT, link-local ou metadados de nuvem —
 * a não ser que a rede interna seja liberada explicitamente. Conferida no cadastro e em cada entrega.
 *
 * <p>A validação devolve o IP conferido, e a entrega conecta <b>nesse</b> IP ({@link EnvioHttp}). Sem
 * isso, um domínio com TTL curto poderia responder um IP público aqui e um interno na conexão
 * (DNS rebinding).
 */
@Component
public class DestinoSeguro {

  /** URL conferida e o endereço em que a entrega deve conectar. */
  public record Destino(URI uri, InetAddress endereco, int porta) {}

  private final boolean permitirHttp;
  private final boolean permitirRedeInterna;

  public DestinoSeguro(@Value("${financeiro.webhooks-saida.permitir-http:false}") boolean permitirHttp,
      @Value("${financeiro.webhooks-saida.permitir-rede-interna:false}") boolean permitirRedeInterna) {
    this.permitirHttp = permitirHttp;
    this.permitirRedeInterna = permitirRedeInterna;
  }

  public Destino validar(String url) {
    URI u;
    try {
      u = URI.create(url.trim());
    } catch (IllegalArgumentException e) {
      throw ApiException.campo("url", "URL_INVALIDA", "URL inválida.");
    }
    String esquema = u.getScheme() == null ? "" : u.getScheme().toLowerCase(Locale.ROOT);
    if (!esquema.equals("https") && !(permitirHttp && esquema.equals("http"))) {
      throw ApiException.campo("url", "URL_INSEGURA", "Use uma URL https://.");
    }
    if (u.getHost() == null || u.getUserInfo() != null) throw ApiException.campo("url", "URL_INVALIDA", "URL sem host ou com credenciais.");
    InetAddress[] enderecos;
    try {
      enderecos = InetAddress.getAllByName(u.getHost());
    } catch (UnknownHostException e) {
      throw ApiException.campo("url", "HOST_DESCONHECIDO", "Não foi possível resolver o endereço " + u.getHost() + ".");
    }
    if (!permitirRedeInterna) {
      // Todos os endereços do nome precisam ser públicos: senão bastaria um A público e outro interno.
      for (InetAddress a : enderecos) {
        if (interno(a)) throw ApiException.campo("url", "URL_REDE_INTERNA", "O destino aponta para a rede interna; use um endereço público.");
      }
    }
    int porta = u.getPort() != -1 ? u.getPort() : esquema.equals("https") ? 443 : 80;
    return new Destino(u, enderecos[0], porta);
  }

  static boolean interno(InetAddress a) {
    if (a.isLoopbackAddress() || a.isSiteLocalAddress() || a.isLinkLocalAddress() || a.isAnyLocalAddress()
        || a.isMulticastAddress()) {
      return true;
    }
    byte[] b = a.getAddress();
    if (a instanceof Inet4Address) {
      int x = b[0] & 0xFF;
      int y = b[1] & 0xFF;
      return x == 0                                  // 0.0.0.0/8
          || (x == 100 && (y & 0xC0) == 64)          // 100.64.0.0/10 (CGNAT, usado por nuvens e Tailscale)
          || (x == 169 && y == 254)                  // link-local / metadados de nuvem
          || (x == 192 && y == 0 && (b[2] & 0xFF) == 0) // 192.0.0.0/24
          || (x == 198 && (y & 0xFE) == 18)          // 198.18.0.0/15 (testes de rede)
          || x >= 240;                               // reservado e broadcast
    }
    return b.length == 16 && (b[0] & 0xFE) == 0xFC;  // fc00::/7 (IPv6 privado)
  }
}
