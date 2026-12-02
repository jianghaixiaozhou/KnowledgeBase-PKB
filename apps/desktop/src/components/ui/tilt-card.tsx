import { useRef, type ButtonHTMLAttributes, type HTMLAttributes, type MouseEvent, type ReactNode } from "react"

interface BaseTiltProps {
  children: ReactNode
  className?: string
  maxTilt?: number
}

type TiltButtonProps = BaseTiltProps &
  Omit<ButtonHTMLAttributes<HTMLButtonElement>, "children" | "className"> & {
    as?: "button"
  }

type TiltDivProps = BaseTiltProps &
  Omit<HTMLAttributes<HTMLDivElement>, "children" | "className"> & {
    as: "div"
  }

export type TiltCardProps = TiltButtonProps | TiltDivProps

/**
 * Lightweight 2.5D perspective tilt container with cursor-following specular sheen.
 * Mutates CSS custom properties directly on the DOM node to avoid React re-renders.
 */
export function TiltCard(props: TiltCardProps) {
  const { children, className = "", maxTilt = 5, as = "button", ...rest } = props
  const ref = useRef<HTMLElement | null>(null)

  const handleMove = (e: MouseEvent<HTMLElement>) => {
    const el = ref.current
    if (!el) return
    const rect = el.getBoundingClientRect()
    if (rect.width <= 0 || rect.height <= 0) return
    const px = (e.clientX - rect.left) / rect.width
    const py = (e.clientY - rect.top) / rect.height
    const rx = (0.5 - py) * (maxTilt * 2)
    const ry = (px - 0.5) * (maxTilt * 2)
    el.style.setProperty("--tilt-rx", `${rx.toFixed(2)}deg`)
    el.style.setProperty("--tilt-ry", `${ry.toFixed(2)}deg`)
    el.style.setProperty("--mx", `${(px * 100).toFixed(1)}%`)
    el.style.setProperty("--my", `${(py * 100).toFixed(1)}%`)
  }

  const handleLeave = () => {
    const el = ref.current
    if (!el) return
    el.style.setProperty("--tilt-rx", "0deg")
    el.style.setProperty("--tilt-ry", "0deg")
    el.style.setProperty("--mx", "50%")
    el.style.setProperty("--my", "0%")
  }

  if (as === "div") {
    const divProps = rest as HTMLAttributes<HTMLDivElement>
    return (
      <div
        ref={(node) => {
          ref.current = node
        }}
        onMouseMove={(e) => {
          handleMove(e)
          divProps.onMouseMove?.(e)
        }}
        onMouseLeave={(e) => {
          handleLeave()
          divProps.onMouseLeave?.(e)
        }}
        className={`tilt-25d ${className}`}
        {...divProps}
      >
        {children}
      </div>
    )
  }

  const btnProps = rest as ButtonHTMLAttributes<HTMLButtonElement>
  return (
    <button
      ref={(node) => {
        ref.current = node
      }}
      type={btnProps.type ?? "button"}
      onMouseMove={(e) => {
        handleMove(e)
        btnProps.onMouseMove?.(e)
      }}
      onMouseLeave={(e) => {
        handleLeave()
        btnProps.onMouseLeave?.(e)
      }}
      className={`tilt-25d ${className}`}
      {...btnProps}
    >
      {children}
    </button>
  )
}
