package br.com.erp.financeiro.webhooks.saida;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import javax.net.ssl.SNIHostName;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * POST HTTP/1.1 mínimo, conectando no IP já validado por {@link DestinoSeguro} (contra DNS rebinding).
 * Em HTTPS, o TLS usa o nome original no SNI e confere o certificado por esse nome, como um cliente
 * comum. Só o código de status interessa à entrega; redirecionamento não é seguido (3xx é falha).
 */
final class EnvioHttp {

  static final int TIMEOUT_CONEXAO_MS = 5_000;
  static final int TIMEOUT_LEITURA_MS = 10_000;

  private EnvioHttp() {}

  static int post(DestinoSeguro.Destino d, Map<String, String> cabecalhos, String corpo) throws IOException {
    URI u = d.uri();
    String host = u.getHost();
    Socket bruto = new Socket();
    try {
      bruto.connect(new InetSocketAddress(d.endereco(), d.porta()), TIMEOUT_CONEXAO_MS);
      bruto.setSoTimeout(TIMEOUT_LEITURA_MS);
      Socket s = bruto;
      if ("https".equalsIgnoreCase(u.getScheme())) {
        SSLSocket tls = (SSLSocket) ((SSLSocketFactory) SSLSocketFactory.getDefault()).createSocket(bruto, host, d.porta(), true);
        SSLParameters p = tls.getSSLParameters();
        p.setEndpointIdentificationAlgorithm("HTTPS"); // confere o certificado pelo nome do host
        if (!host.contains(":") && !host.matches("[0-9.]+")) p.setServerNames(List.of(new SNIHostName(host)));
        tls.setSSLParameters(p);
        tls.startHandshake();
        s = tls;
      }
      byte[] bytes = corpo.getBytes(StandardCharsets.UTF_8);
      String caminho = (u.getRawPath() == null || u.getRawPath().isEmpty() ? "/" : u.getRawPath())
          + (u.getRawQuery() == null ? "" : "?" + u.getRawQuery());
      boolean portaPadrao = u.getPort() == -1;
      StringBuilder req = new StringBuilder()
          .append("POST ").append(caminho).append(" HTTP/1.1\r\n")
          .append("Host: ").append(host.contains(":") ? "[" + host + "]" : host).append(portaPadrao ? "" : ":" + d.porta()).append("\r\n")
          .append("Content-Length: ").append(bytes.length).append("\r\n")
          .append("Connection: close\r\n");
      for (Map.Entry<String, String> c : cabecalhos.entrySet()) {
        if (c.getValue().indexOf('\r') >= 0 || c.getValue().indexOf('\n') >= 0) throw new IllegalArgumentException("Cabeçalho inválido");
        req.append(c.getKey()).append(": ").append(c.getValue()).append("\r\n");
      }
      req.append("\r\n");
      OutputStream out = s.getOutputStream();
      out.write(req.toString().getBytes(StandardCharsets.ISO_8859_1));
      out.write(bytes);
      out.flush();
      String linha = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.ISO_8859_1)).readLine();
      // "HTTP/1.1 204 No Content"
      if (linha == null || !linha.startsWith("HTTP/") || linha.split(" ").length < 2) throw new IOException("Resposta HTTP inválida");
      return Integer.parseInt(linha.split(" ")[1]);
    } finally {
      bruto.close();
    }
  }
}
