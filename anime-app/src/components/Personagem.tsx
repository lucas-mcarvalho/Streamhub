import { Tv } from 'lucide-react'

/**
 * O personagem do app Animes ainda não foi escolhido: por enquanto, um ícone neutro num círculo.
 * Para trocar, basta pôr aqui o caminho da imagem (quadrada, com fundo transparente); as telas não mudam.
 */
const IMAGE: string | undefined = undefined

export function Personagem({ className = '' }: { className?: string }) {
  if (IMAGE) return <img src={IMAGE} alt="" aria-hidden="true" className={`mascot block aspect-square object-contain ${className}`} />
  return (
    <span aria-hidden="true" className={`mascot grid aspect-square place-items-center rounded-full bg-accent-500 text-onaccent shadow-xl shadow-accent-500/30 ${className}`}>
      <Tv className="h-1/2 w-1/2" />
    </span>
  )
}
