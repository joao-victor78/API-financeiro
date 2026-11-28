import { useCallback, useEffect, useState } from 'react'
import { FileText, QrCode, ShieldAlert } from 'lucide-react'
import { Badge, Button, EmptyState, Input, Spinner } from '@/components/ui'
import { Copiar } from '@/components/modulo'
import { brl, competencia, corDoStatus, data, dataHora, ROTULOS } from '@/lib/formato'

/**
 * Portal do cliente (§46), fora da casca e sem login: /modulos/financeiro/portal#<token>.
 * O token fica depois do "#" (o navegador não o envia ao servidor de arquivos) e vai à API só no
 * cabeçalho X-Portal-Token. O cliente vê as cobranças da própria empresa, gera o PIX e o boleto.
 */
interface PagamentoDoCliente {
  pagamentoId: string
  meio: 'PIX' | 'BOLETO' | 'CARTAO' | 'TRANSFERENCIA'
  valor: number
  pixCopiaCola: string | null
  pixQrCode: string | null
  boletoUrl: string | null
  boletoLinhaDigitavel: string | null
  expiraEm: string | null
}

interface CobrancaDoCliente {
  id: string
  descricao: string | null
  competencia: string
  vencimento: string
  valor: number
  valorPago: number
  saldo: number
  status: string
  diasAtraso: number
  pagavel: boolean
  pagamentosPendentes: PagamentoDoCliente[]
}

interface DadosDoPortal {
  acessoExpiraEm: string
  totalEmAberto: number
  cobrancas: CobrancaDoCliente[]
}

const tokenDoLink = () => decodeURIComponent(window.location.hash.replace(/^#/, ''))

async function chamar<T>(caminho: string, metodo = 'GET'): Promise<T> {
  const r = await fetch(`/public/financeiro/portal${caminho}`, {
    method: metodo,
    cache: 'no-store',
    headers: { 'X-Portal-Token': tokenDoLink() },
    referrerPolicy: 'no-referrer',
  })
  const corpo = await r.json().catch(() => null)
  if (!r.ok || !corpo?.success) {
    const erro = new Error(corpo?.message ?? 'Não foi possível falar com o financeiro agora.') as Error & { status?: number }
    erro.status = r.status
    throw erro
  }
  return corpo.data as T
}

export function Portal() {
  const [dados, setDados] = useState<DadosDoPortal | null>(null)
  const [erro, setErro] = useState<{ texto: string; status?: number } | null>(null)

  const carregar = useCallback(() => {
    chamar<DadosDoPortal>('')
      .then((d) => {
        setDados(d)
        setErro(null)
      })
      .catch((e: Error & { status?: number }) => setErro({ texto: e.message, status: e.status }))
  }, [])

  useEffect(() => {
    document.title = 'Suas cobranças'
    carregar()
  }, [carregar])

  return (
    <div className="min-h-screen bg-fundo text-texto">
      <header className="bg-brand-950 px-4 py-5 text-white">
        <div className="mx-auto max-w-3xl">
          <p className="text-sm text-brand-300">Portal do cliente</p>
          <h1 className="text-xl font-bold">Suas cobranças</h1>
        </div>
      </header>
      <main className="mx-auto max-w-3xl px-4 py-6">
        {!dados && !erro && <Spinner />}
        {erro && (
          <EmptyState icon={<ShieldAlert aria-hidden />} title={erro.status === 401 ? 'Link inválido ou expirado' : 'Não foi possível carregar'}
            action={erro.status !== 401 && <Button variant="outline" onClick={carregar}>Tentar de novo</Button>}>
            {erro.texto}
          </EmptyState>
        )}
        {dados && <Lista dados={dados} aoMudar={carregar} />}
      </main>
    </div>
  )
}

function Lista({ dados, aoMudar }: { dados: DadosDoPortal; aoMudar: () => void }) {
  const abertas = dados.cobrancas.filter((c) => c.pagavel)
  const pagas = dados.cobrancas.filter((c) => !c.pagavel)
  return (
    <>
      <section aria-label="Resumo" className="mb-6 rounded-xl border border-borda bg-superficie p-5">
        <p className="text-sm text-texto-2">Total em aberto</p>
        <p className="text-3xl font-bold text-titulo">{brl(dados.totalEmAberto)}</p>
        <p className="mt-1 text-xs text-texto-3">Este link vale até {dataHora(dados.acessoExpiraEm)}.</p>
      </section>
      <h2 className="mb-3 text-sm font-semibold uppercase tracking-wide text-texto-3">Em aberto</h2>
      {abertas.length === 0 && <p className="mb-6 text-sm text-texto-2">Nenhuma cobrança em aberto. Obrigado!</p>}
      <div className="mb-8 space-y-3">
        {abertas.map((c) => <CartaoCobranca key={c.id} c={c} aoMudar={aoMudar} />)}
      </div>
      {pagas.length > 0 && (
        <>
          <h2 className="mb-3 text-sm font-semibold uppercase tracking-wide text-texto-3">Pagas nos últimos 12 meses</h2>
          <ul className="divide-y divide-borda rounded-xl border border-borda bg-superficie">
            {pagas.map((c) => (
              <li key={c.id} className="flex items-center justify-between gap-3 px-4 py-3 text-sm">
                <span className="min-w-0 truncate">{c.descricao ?? 'Cobrança'} · {competencia(c.competencia)}</span>
                <span className="shrink-0 font-medium">{brl(c.valorPago)}</span>
              </li>
            ))}
          </ul>
        </>
      )}
    </>
  )
}

function CartaoCobranca({ c, aoMudar }: { c: CobrancaDoCliente; aoMudar: () => void }) {
  const [ocupado, setOcupado] = useState<'PIX' | 'BOLETO' | null>(null)
  const [falha, setFalha] = useState<string | null>(null)
  const pix = c.pagamentosPendentes.find((p) => p.meio === 'PIX')
  const boleto = c.pagamentosPendentes.find((p) => p.meio === 'BOLETO')

  const gerar = (meio: 'PIX' | 'BOLETO') => {
    setOcupado(meio)
    setFalha(null)
    chamar<PagamentoDoCliente>(`/cobrancas/${c.id}/${meio === 'PIX' ? 'pix' : 'boleto'}`, 'POST')
      .then(aoMudar)
      .catch((e: Error) => setFalha(e.message))
      .finally(() => setOcupado(null))
  }

  return (
    <article className="rounded-xl border border-borda bg-superficie p-4">
      <div className="flex flex-wrap items-start justify-between gap-2">
        <div className="min-w-0">
          <h3 className="font-semibold text-titulo">{c.descricao ?? 'Cobrança'}</h3>
          <p className="text-sm text-texto-2">
            Referente a {competencia(c.competencia)} · vence {data(c.vencimento)}
            {c.diasAtraso > 0 && <span className="text-red-600 dark:text-red-400"> · {c.diasAtraso} dia(s) em atraso</span>}
          </p>
        </div>
        <div className="text-right">
          <p className="text-lg font-bold text-titulo">{brl(c.saldo)}</p>
          <Badge variant={corDoStatus(c.status)}>{ROTULOS[c.status] ?? c.status}</Badge>
        </div>
      </div>
      {c.valorPago > 0 && <p className="mt-1 text-xs text-texto-3">Já pago: {brl(c.valorPago)} de {brl(c.valor)}</p>}

      <div className="mt-4 flex flex-wrap gap-2">
        {!pix && <Button size="sm" loading={ocupado === 'PIX'} onClick={() => gerar('PIX')}><QrCode aria-hidden className="size-4" /> Pagar com PIX</Button>}
        {!boleto && <Button size="sm" variant="outline" loading={ocupado === 'BOLETO'} onClick={() => gerar('BOLETO')}><FileText aria-hidden className="size-4" /> Gerar boleto</Button>}
      </div>
      {falha && <p role="alert" className="mt-2 text-sm text-red-600 dark:text-red-400">{falha}</p>}

      {pix && (
        <div className="mt-4 grid gap-4 rounded-lg bg-superficie-2 p-4 sm:grid-cols-[auto_1fr]">
          {pix.pixQrCode && <img src={pix.pixQrCode} alt="QR Code do PIX" className="size-44 rounded bg-white p-2" />}
          <div className="min-w-0">
            <p className="mb-1 text-sm font-medium text-titulo">PIX copia e cola</p>
            <div className="flex gap-2">
              <Input readOnly value={pix.pixCopiaCola ?? ''} className="flex-1 font-mono text-xs" aria-label="Código PIX copia e cola" />
              {pix.pixCopiaCola && <Copiar texto={pix.pixCopiaCola} />}
            </div>
            {pix.expiraEm && <p className="mt-2 text-xs text-texto-3">Válido até {dataHora(pix.expiraEm)}. A baixa é automática assim que o banco confirmar.</p>}
          </div>
        </div>
      )}
      {boleto && (
        <div className="mt-4 rounded-lg bg-superficie-2 p-4">
          <p className="mb-1 text-sm font-medium text-titulo">Boleto</p>
          <div className="flex flex-wrap gap-2">
            <Input readOnly value={boleto.boletoLinhaDigitavel ?? ''} className="min-w-0 flex-1 font-mono text-xs" aria-label="Linha digitável do boleto" />
            {boleto.boletoLinhaDigitavel && <Copiar texto={boleto.boletoLinhaDigitavel} />}
            {boleto.boletoUrl && (
              <a href={boleto.boletoUrl} target="_blank" rel="noopener noreferrer"
                className="inline-flex items-center rounded-md border border-borda-forte px-3 py-1.5 text-sm text-texto hover:bg-superficie">
                Abrir boleto
              </a>
            )}
          </div>
        </div>
      )}
    </article>
  )
}
