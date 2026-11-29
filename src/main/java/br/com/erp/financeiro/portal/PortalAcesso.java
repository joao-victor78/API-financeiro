package br.com.erp.financeiro.portal;

import br.com.erp.financeiro.comum.EntidadeBase;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** Link de acesso de uma empresa ao portal do cliente (§46). Só o hash do token fica no banco. */
@Entity
@Table(name = "portal_acessos")
public class PortalAcesso extends EntidadeBase {

  @Column(name = "empresa_id", nullable = false, updatable = false)
  private UUID empresaId;

  @Column(name = "token_hash", nullable = false, updatable = false, length = 64)
  private String tokenHash;

  @Column(name = "expira_em", nullable = false)
  private OffsetDateTime expiraEm;

  @Column(name = "revogado_em")
  private OffsetDateTime revogadoEm;

  @Column(name = "ultimo_acesso_em")
  private OffsetDateTime ultimoAcessoEm;

  @Column(nullable = false)
  private int acessos;

  @Column(name = "enviado_para")
  private String enviadoPara;

  protected PortalAcesso() {}

  public PortalAcesso(UUID empresaId, String tokenHash, OffsetDateTime expiraEm) {
    this.empresaId = empresaId;
    this.tokenHash = tokenHash;
    this.expiraEm = expiraEm;
  }

  public boolean valido(OffsetDateTime agora) {
    return getDeletedAt() == null && revogadoEm == null && expiraEm.isAfter(agora);
  }

  public void revogar(OffsetDateTime agora) {
    if (revogadoEm == null) revogadoEm = agora;
  }

  public void registrarEnvio(String para) {
    this.enviadoPara = para;
  }

  public Map<String, Object> instantaneo() {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("empresaId", empresaId);
    m.put("expiraEm", expiraEm);
    m.put("revogadoEm", revogadoEm);
    m.put("enviadoPara", enviadoPara);
    return m;
  }

  public UUID getEmpresaId() {
    return empresaId;
  }

  public OffsetDateTime getExpiraEm() {
    return expiraEm;
  }

  public OffsetDateTime getRevogadoEm() {
    return revogadoEm;
  }

  public OffsetDateTime getUltimoAcessoEm() {
    return ultimoAcessoEm;
  }

  public int getAcessos() {
    return acessos;
  }

  public String getEnviadoPara() {
    return enviadoPara;
  }
}
