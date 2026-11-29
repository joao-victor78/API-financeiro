import { useEffect, useId, useRef, useState, type ReactNode } from 'react'
import { FormField, Input, cx } from '@/components/ui'
import { api } from '@/plataforma/api'
import { useEmpresas } from '@/lib/empresas'

/**
 * Escolha de um registro de outro módulo (empresa, serviço, usuário, contrato) pela busca global de
 * cada módulo (Contrato §8.6): GET /api/{modulo}/busca?q=, até 5 resultados, já filtrados pela
 * permissão do usuário. O Financeiro guarda só o id (RN-03).
 *
 * Se o módulo estiver fora do ar ou o usuário não puder buscar nele (403), o campo aceita colar o id,
 * para a tela continuar usável (RNF-09). Nenhum id é inventado aqui.
 */
export type ModuloDeBusca = 'crm' | 'produtos' | 'identity' | 'contratos' | 'financeiro'

export interface Resultado {
  id: string
  titulo: string
  subtitulo?: string | null
  rota?: string
}

const ROTULO: Record<ModuloDeBusca, string> = {
  crm: 'CRM',
  produtos: 'Produtos e Serviços',
  identity: 'usuários da plataforma',
  contratos: 'Contratos',
  financeiro: 'Financeiro',
}

const UUID = /^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$/

/** Nomes já vistos nesta sessão, para mostrar o escolhido quando o formulário reabre. */
const nomes = new Map<string, string>()

export function lembrarNome(id: string, nome: string) {
  if (id && nome) nomes.set(id, nome)
}

interface Props {
  label: string
  modulo: ModuloDeBusca
  valor: string
  onChange: (id: string, escolhido?: Resultado) => void
  required?: boolean
  erro?: string | null
  /** Nome já conhecido do registro (ex.: razão social lida em lote do CRM). */
  nome?: string | null
  /** Para a busca do próprio Financeiro, que mistura cobranças, contas e notas: filtra pela rota. */
  filtro?: (r: Resultado) => boolean
  placeholder?: string
  /** Sem rótulo visível, para barras de filtro (o rótulo vira aria-label). */
  compacto?: boolean
}

/** Fora do componente: declarada dentro, seria recriada a cada tecla e o campo perderia o foco. */
function Moldura({ compacto, label, required, erro, dica, htmlFor, children }: {
  compacto?: boolean; label: string; required?: boolean; erro?: string | null; dica?: string; htmlFor: string; children: ReactNode
}) {
  if (compacto) return <div className="w-72">{children}</div>
  return <FormField label={label} required={required} error={erro} hint={dica} htmlFor={htmlFor}>{children}</FormField>
}

export function CampoReferencia({ label, modulo, valor, onChange, required, erro, nome, filtro, placeholder, compacto }: Props) {
  const idCampo = useId()
  const [texto, setTexto] = useState('')
  const [aberto, setAberto] = useState(false)
  const [resultados, setResultados] = useState<Resultado[]>([])
  const [buscando, setBuscando] = useState(false)
  const [falha, setFalha] = useState<string | null>(null)
  const [manual, setManual] = useState(false)
  const caixa = useRef<HTMLDivElement>(null)

  // Empresa já salva: razão social em lote do CRM (o mesmo cache das listagens).
  const empresas = useEmpresas(modulo === 'crm' && valor && !nome && !nomes.has(valor) ? [valor] : [])
  const doCrm = modulo === 'crm' && valor ? empresas.nome(valor) : null
  const nomeAtual = valor
    ? (nome ?? nomes.get(valor) ?? (doCrm && !doCrm.startsWith(`Empresa ${valor.slice(0, 8)}`) ? doCrm : null))
    : null

  useEffect(() => {
    if (!aberto || texto.trim().length < 2) {
      setResultados([])
      return
    }
    let vivo = true
    const t = setTimeout(() => {
      setBuscando(true)
      api<Resultado[]>(`/api/${modulo}/busca`, { query: { q: texto.trim() }, timeoutMs: 3000 })
        .then((r) => {
          if (!vivo) return
          const lista = (r.data ?? []).filter((x) => (filtro ? filtro(x) : true))
          setResultados(lista)
          setFalha(null)
        })
        .catch((e: { status?: number }) => {
          if (!vivo) return
          setResultados([])
          setFalha(e?.status === 403 ? `Sem permissão para buscar em ${ROTULO[modulo]}.` : `${ROTULO[modulo]} indisponível agora.`)
        })
        .finally(() => vivo && setBuscando(false))
    }, 250)
    return () => {
      vivo = false
      clearTimeout(t)
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [texto, aberto, modulo])

  useEffect(() => {
    const fora = (e: MouseEvent) => {
      if (caixa.current && !caixa.current.contains(e.target as Node)) setAberto(false)
    }
    document.addEventListener('mousedown', fora)
    return () => document.removeEventListener('mousedown', fora)
  }, [])

  const escolher = (r: Resultado) => {
    lembrarNome(r.id, r.titulo)
    onChange(r.id, r)
    setTexto('')
    setAberto(false)
  }

  if (manual) {
    return (
      <Moldura compacto={compacto} label={label} required={required} erro={erro} htmlFor={idCampo} dica={`Cole o id do registro em ${ROTULO[modulo]}.`}>
        <div className="flex gap-2">
          <Input id={idCampo} aria-label={compacto ? label : undefined} required={required} value={valor} onChange={(e) => onChange(e.target.value.trim())}
            pattern={UUID.source} placeholder="00000000-0000-0000-0000-000000000000" className="flex-1 font-mono text-xs" invalid={!!erro} />
          <button type="button" className="text-xs text-brand-600 hover:underline dark:text-brand-300" onClick={() => setManual(false)}>Buscar</button>
        </div>
      </Moldura>
    )
  }

  return (
    <Moldura compacto={compacto} label={label} required={required} erro={erro} htmlFor={idCampo}>
      <div ref={caixa} className="relative">
        {valor && !aberto ? (
          <div className="flex items-center gap-2 rounded-md border border-borda-forte bg-superficie px-3 py-2 text-sm text-texto">
            <span className="flex-1 truncate" title={valor}>
              {nomeAtual ?? <span className="font-mono text-xs text-texto-3">{valor.slice(0, 8)}…</span>}
            </span>
            <button type="button" className="text-xs text-brand-600 hover:underline dark:text-brand-300" onClick={() => setAberto(true)}>Trocar</button>
            {!required && (
              <button type="button" aria-label={`Limpar ${label}`} className="text-xs text-texto-3 hover:text-red-600" onClick={() => onChange('')}>✕</button>
            )}
          </div>
        ) : (
          <Input id={idCampo} aria-label={compacto ? label : undefined} value={texto} autoComplete="off" role="combobox" aria-expanded={aberto && resultados.length > 0}
            aria-controls={`${idCampo}-lista`} invalid={!!erro}
            placeholder={placeholder ?? `Digite para buscar em ${ROTULO[modulo]}`}
            onFocus={() => setAberto(true)}
            onChange={(e) => {
              setTexto(e.target.value)
              setAberto(true)
            }}
            // required sem valor escolhido: o navegador bloqueia o envio
            required={required && !valor}
          />
        )}
        {aberto && (texto.trim().length >= 2 || falha) && (
          <ul id={`${idCampo}-lista`} role="listbox"
            className="absolute z-20 mt-1 max-h-64 w-full overflow-auto rounded-md border border-borda bg-superficie py-1 text-sm text-texto shadow-lg">
            {buscando && <li className="px-3 py-2 text-texto-3">Buscando…</li>}
            {!buscando && falha && (
              <li className="px-3 py-2 text-texto-3">
                {falha}{' '}
                <button type="button" className="text-brand-600 hover:underline dark:text-brand-300" onClick={() => setManual(true)}>Informar o id</button>
              </li>
            )}
            {!buscando && !falha && resultados.length === 0 && texto.trim().length >= 2 && (
              <li className="px-3 py-2 text-texto-3">Nada encontrado para "{texto.trim()}".</li>
            )}
            {resultados.map((r) => (
              <li key={r.id} role="option" aria-selected={r.id === valor}>
                <button type="button" onClick={() => escolher(r)}
                  className={cx('block w-full px-3 py-2 text-left hover:bg-brand-50 dark:hover:bg-superficie-2', r.id === valor && 'font-medium')}>
                  <span className="block truncate">{r.titulo}</span>
                  {r.subtitulo && <span className="block truncate text-xs text-texto-3">{r.subtitulo}</span>}
                </button>
              </li>
            ))}
          </ul>
        )}
      </div>
    </Moldura>
  )
}
