package br.com.erp.financeiro.portal;

import br.com.erp.financeiro.api.Resposta;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.net.URI;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Administração dos links do portal do cliente (§46), pelo usuário interno do financeiro. */
@Tag(name = "portal")
@RestController
@RequestMapping("/api/financeiro/portal/acessos")
public class PortalController {

  public record AcessoEntrada(
      @NotNull(message = "obrigatório") UUID empresaId,
      @Min(value = 1, message = "no mínimo 1 dia") @Max(value = PortalService.DIAS_MAXIMO, message = "no máximo 90 dias") Integer diasValidade,
      Boolean enviarEmail) {}

  /** O link só aparece na criação: o token não é guardado e não pode ser mostrado de novo. */
  public record AcessoCriadoSaida(UUID id, UUID empresaId, OffsetDateTime expiraEm, String link, boolean emailEnviado,
      String enviadoPara) {}

  public record AcessoSaida(UUID id, UUID empresaId, OffsetDateTime expiraEm, OffsetDateTime revogadoEm, boolean valido,
      int acessos, OffsetDateTime ultimoAcessoEm, String enviadoPara, UUID createdBy, OffsetDateTime createdAt) {

    static AcessoSaida de(PortalAcesso a, OffsetDateTime agora) {
      return new AcessoSaida(a.getId(), a.getEmpresaId(), a.getExpiraEm(), a.getRevogadoEm(), a.valido(agora), a.getAcessos(),
          a.getUltimoAcessoEm(), a.getEnviadoPara(), a.getCreatedBy(), a.getCreatedAt());
    }
  }

  private final PortalService portal;
  private final br.com.erp.financeiro.comum.Relogio relogio;

  public PortalController(PortalService portal, br.com.erp.financeiro.comum.Relogio relogio) {
    this.portal = portal;
    this.relogio = relogio;
  }

  @Operation(summary = "Gerar link do portal do cliente para uma empresa (e enviar por e-mail)")
  @PostMapping
  @PreAuthorize("hasAuthority('financeiro.portal.administrar')")
  public ResponseEntity<Resposta<AcessoCriadoSaida>> criar(@Valid @RequestBody AcessoEntrada e) {
    PortalService.AcessoCriado c = portal.criar(e.empresaId(), e.diasValidade(), e.enviarEmail() == null || e.enviarEmail());
    PortalAcesso a = c.acesso();
    String msg = c.emailEnviado() ? "Link gerado e enviado para " + a.getEnviadoPara() + "."
        : "Link gerado. Copie e envie ao cliente: ele não será mostrado de novo.";
    return ResponseEntity.created(URI.create("/api/financeiro/portal/acessos/" + a.getId()))
        .body(Resposta.ok(new AcessoCriadoSaida(a.getId(), a.getEmpresaId(), a.getExpiraEm(), c.link(), c.emailEnviado(),
            a.getEnviadoPara()), msg));
  }

  @Operation(summary = "Links do portal de uma empresa (sem o token)")
  @GetMapping
  @PreAuthorize("hasAuthority('financeiro.portal.administrar')")
  public Resposta<List<AcessoSaida>> listar(@RequestParam UUID empresaId) {
    OffsetDateTime agora = relogio.agoraUtc();
    return Resposta.ok(portal.daEmpresa(empresaId).stream().map(a -> AcessoSaida.de(a, agora)).toList());
  }

  @Operation(summary = "Revogar um link do portal")
  @DeleteMapping("/{id}")
  @PreAuthorize("hasAuthority('financeiro.portal.administrar')")
  public Resposta<AcessoSaida> revogar(@PathVariable UUID id) {
    return Resposta.ok(AcessoSaida.de(portal.revogar(id), relogio.agoraUtc()), "Link revogado.");
  }
}
