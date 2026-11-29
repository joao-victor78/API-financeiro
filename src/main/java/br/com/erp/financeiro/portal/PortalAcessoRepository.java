package br.com.erp.financeiro.portal;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

/** Consultas JPQL: o Hibernate acrescenta tenant_id = tenant do contexto (@TenantId). */
public interface PortalAcessoRepository extends JpaRepository<PortalAcesso, UUID> {

  @Query("select a from PortalAcesso a where a.deletedAt is null and a.empresaId = :empresa order by a.createdAt desc, a.id")
  List<PortalAcesso> daEmpresa(UUID empresa);
}
