import { useState } from 'react'
import { Link2, Mail, Plus } from 'lucide-react'
import { Badge, Button, Checkbox, FormField, Input, Modal } from '@/components/ui'
import { Conteudo, Copiar, linha, Tabela, Td, Th } from '@/components/modulo'
import { useAcao, useDados } from '@/lib/hooks'
import { dataHora } from '@/lib/formato'
import { api } from '@/plataforma/api'

interface Acesso {
  id: string
  expiraEm: string
  revogadoEm: string | null
  valido: boolean
  acessos: number
  ultimoAcessoEm: string | null
  enviadoPara: string | null
  createdAt: string
}

interface AcessoCriado {
  id: string
  link: string
  emailEnviado: boolean
  enviadoPara: string | null
}

/**
 * Links do portal do cliente (§46) de uma empresa: gerar (e enviar por e-mail ao contato do CRM),
 * ver quantas vezes foi aberto e revogar. O link só aparece uma vez, na criação.
 */
export function PortalLinks({ empresaId, nomeEmpresa, aoFechar }: { empresaId: string; nomeEmpresa: string; aoFechar: () => void }) {
  const lista = useDados<Acesso[]>('/portal/acessos', { empresaId })
  const { executar, ocupado } = useAcao()
  const [dias, setDias] = useState('30')
  const [enviarEmail, setEnviarEmail] = useState(true)
  const [novo, setNovo] = useState<AcessoCriado | null>(null)

  const gerar = () =>
    void executar(() => api<AcessoCriado>('/portal/acessos', { method: 'POST', body: { empresaId, diasValidade: Number(dias), enviarEmail } }), (d) => {
      setNovo(d)
      lista.recarregar()
    })

  const revogar = (id: string) => void executar(() => api(`/portal/acessos/${id}`, { method: 'DELETE' }), () => lista.recarregar())

  return (
    <Modal open onClose={aoFechar} title="Portal do cliente" subtitle={nomeEmpresa}
      footer={<Button variant="outline" onClick={aoFechar}>Fechar</Button>}>
      <p className="mb-4 text-sm text-texto-2">
        Pelo link, o cliente vê as cobranças em aberto, gera o PIX e baixa o boleto, sem precisar de login.
        Quem tiver o link tem acesso: envie só ao contato financeiro da empresa e revogue quando não for mais usado.
      </p>
      <div className="mb-5 flex flex-wrap items-end gap-3">
        <FormField label="Validade (dias)" hint="1 a 90">
          <Input type="number" min={1} max={90} className="w-28" value={dias} onChange={(e) => setDias(e.target.value)} />
        </FormField>
        <label className="flex items-center gap-2 pb-2 text-sm text-texto-2">
          <Checkbox checked={enviarEmail} onChange={(e) => setEnviarEmail(e.target.checked)} /> Enviar por e-mail ao contato do CRM
        </label>
        <Button size="sm" loading={ocupado} onClick={gerar}><Plus aria-hidden className="size-3.5" /> Gerar link</Button>
      </div>
      {novo && (
        <div role="status" className="mb-5 rounded-lg border border-brand-200 bg-brand-50 p-3 text-sm dark:border-brand-800 dark:bg-superficie-2">
          <p className="mb-2 font-medium text-titulo">
            {novo.emailEnviado ? <><Mail aria-hidden className="mr-1 inline size-4" />Enviado para {novo.enviadoPara}.</>
              : <><Link2 aria-hidden className="mr-1 inline size-4" />Copie o link agora: ele não será mostrado de novo.</>}
          </p>
          <div className="flex gap-2">
            <Input readOnly value={novo.link} className="flex-1 font-mono text-xs" aria-label="Link do portal" />
            <Copiar texto={novo.link} />
          </div>
        </div>
      )}
      <Conteudo carga={lista.carga} vazio={(l) => l.length === 0} textoVazio="Nenhum link gerado para esta empresa." recarregar={lista.recarregar}>
        {(l) => (
          <Tabela cabecalho={<><Th>Criado</Th><Th>Validade</Th><Th>Enviado para</Th><Th num>Acessos</Th><Th>Situação</Th><Th /></>}>
            {l.map((a) => (
              <tr key={a.id} className={linha}>
                <Td>{dataHora(a.createdAt)}</Td>
                <Td>{dataHora(a.expiraEm)}</Td>
                <Td>{a.enviadoPara ?? '—'}</Td>
                <Td num>{a.acessos}{a.ultimoAcessoEm && <p className="text-xs text-texto-3">último {dataHora(a.ultimoAcessoEm)}</p>}</Td>
                <Td>{a.valido ? <Badge variant="green">Ativo</Badge> : <Badge variant="gray">{a.revogadoEm ? 'Revogado' : 'Expirado'}</Badge>}</Td>
                <Td>{a.valido && <Button variant="ghost" size="sm" disabled={ocupado} onClick={() => revogar(a.id)}>Revogar</Button>}</Td>
              </tr>
            ))}
          </Tabela>
        )}
      </Conteudo>
    </Modal>
  )
}
