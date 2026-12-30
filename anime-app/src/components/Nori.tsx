/** Nori, o gato alado do MangaVerse, aqui assistindo anime. As quatro poses estão em public/nori.webp (2 × 2). */
const POSE = { pipoca: '0 0', controle: '100% 0', procura: '0 100%', assiste: '100% 100%' }

export function Nori({ pose = 'pipoca', className = '' }: { pose?: keyof typeof POSE; className?: string }) {
  return <span aria-hidden="true" className={`mascot block aspect-square shrink-0 bg-no-repeat ${className}`} style={{ backgroundImage: 'url(./nori.webp)', backgroundSize: '200% 200%', backgroundPosition: POSE[pose] }} />
}
