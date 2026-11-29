package br.com.erp.financeiro.seguranca;

import java.math.BigInteger;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Quem pode dizer o IP do cliente pelo X-Forwarded-For: só o gateway (e proxies) da rede interna.
 * Sem isto, qualquer cliente mandaria o cabeçalho e escolheria o próprio IP — escapando do limite por
 * IP do webhook e falsificando o IP da auditoria.
 *
 * <p>Regra: se a conexão não vem de proxy confiável, vale o endereço da conexão. Se vem, o
 * X-Forwarded-For é lido da direita para a esquerda e vale o primeiro IP que não é de proxy (os da
 * esquerda foram escritos pelo próprio cliente e não são confiáveis).
 */
@Component
public class ProxiesConfiaveis {

  private record Faixa(BigInteger rede, BigInteger mascara, int tamanho) {}

  private static volatile List<Faixa> faixas = ler("127.0.0.0/8,::1/128,10.0.0.0/8,172.16.0.0/12,192.168.0.0/16,fc00::/7");

  public ProxiesConfiaveis(
      @Value("${financeiro.proxies-confiaveis:127.0.0.0/8,::1/128,10.0.0.0/8,172.16.0.0/12,192.168.0.0/16,fc00::/7}") String lista) {
    faixas = ler(lista);
  }

  static String ipDoCliente(String remoto, String xff) {
    if (xff == null || xff.isBlank() || !confiavel(remoto)) return remoto;
    String[] saltos = xff.split(",");
    for (int i = saltos.length - 1; i >= 0; i--) {
      String ip = saltos[i].trim();
      if (ip.isEmpty()) continue;
      if (!confiavel(ip)) return ip;
      if (i == 0) return ip;
    }
    return remoto;
  }

  static boolean confiavel(String ip) {
    BigInteger n = numero(ip);
    if (n == null) return false;
    int tamanho = ip.contains(":") ? 128 : 32;
    for (Faixa f : faixas) {
      if (f.tamanho() == tamanho && n.and(f.mascara()).equals(f.rede())) return true;
    }
    return false;
  }

  private static List<Faixa> ler(String lista) {
    List<Faixa> r = new ArrayList<>();
    for (String cidr : Arrays.stream(lista.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList()) {
      String[] partes = cidr.split("/");
      BigInteger rede = numero(partes[0]);
      if (rede == null) throw new IllegalArgumentException("Faixa inválida em financeiro.proxies-confiaveis: " + cidr);
      int tamanho = partes[0].contains(":") ? 128 : 32;
      int prefixo = partes.length > 1 ? Integer.parseInt(partes[1]) : tamanho;
      BigInteger mascara = BigInteger.ONE.shiftLeft(tamanho).subtract(BigInteger.ONE)
          .xor(BigInteger.ONE.shiftLeft(tamanho - prefixo).subtract(BigInteger.ONE));
      r.add(new Faixa(rede.and(mascara), mascara, tamanho));
    }
    return List.copyOf(r);
  }

  /** Só literais de IP: nunca resolve nome (o cabeçalho é texto do cliente). */
  private static BigInteger numero(String ip) {
    if (ip == null || ip.isBlank() || !ip.matches("[0-9a-fA-F:.]+")) return null;
    try {
      return new BigInteger(1, InetAddress.getByName(ip).getAddress());
    } catch (Exception e) {
      return null;
    }
  }
}
