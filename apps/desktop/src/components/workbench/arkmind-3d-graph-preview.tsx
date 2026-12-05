import { useEffect, useRef, useState } from "react"
import * as THREE from "three"

interface GraphNodeInput {
  label: string
  weight?: number
}

interface ArkMind3dGraphPreviewProps {
  nodes: GraphNodeInput[]
  onOpenFullGraph: () => void
}

/**
 * Interactive dark-indigo 3D Constellation Knowledge Graph preview using Three.js.
 * Renders glowing 3D spheres connected by luminous filaments in 3D space.
 */
export function ArkMind3dGraphPreview({ nodes, onOpenFullGraph }: ArkMind3dGraphPreviewProps) {
  const containerRef = useRef<HTMLDivElement | null>(null)
  const [webglFailed, setWebglFailed] = useState(false)

  useEffect(() => {
    const container = containerRef.current
    if (!container) return

    let renderer: THREE.WebGLRenderer
    try {
      renderer = new THREE.WebGLRenderer({ antialias: true, alpha: true })
    } catch {
      setWebglFailed(true)
      return
    }

    renderer.setPixelRatio(Math.min(window.devicePixelRatio || 1, 2))
    container.innerHTML = ""
    container.appendChild(renderer.domElement)
    renderer.domElement.style.display = "block"
    renderer.domElement.style.width = "100%"
    renderer.domElement.style.height = "100%"

    const scene = new THREE.Scene()
    const camera = new THREE.PerspectiveCamera(42, 1.7, 0.1, 100)
    camera.position.set(0, 0.3, 6.2)

    const ambient = new THREE.AmbientLight(0x94a3ff, 0.9)
    scene.add(ambient)
    const key = new THREE.PointLight(0x93c5fd, 2.2, 20)
    key.position.set(3, 4, 5)
    scene.add(key)
    const warm = new THREE.PointLight(0xfde68a, 1.4, 18)
    warm.position.set(-4, -2, 4)
    scene.add(warm)

    const constellation = new THREE.Group()
    scene.add(constellation)

    const count = Math.max(10, Math.min(20, nodes.length || 14))
    const positions: THREE.Vector3[] = []
    const sphereMats = [
      new THREE.MeshStandardMaterial({ color: 0x818cf8, emissive: 0x4f46e5, emissiveIntensity: 0.75, roughness: 0.2 }),
      new THREE.MeshStandardMaterial({ color: 0x93c5fd, emissive: 0x2563eb, emissiveIntensity: 0.7, roughness: 0.2 }),
      new THREE.MeshStandardMaterial({ color: 0xfef08a, emissive: 0xd97706, emissiveIntensity: 0.65, roughness: 0.25 }),
      new THREE.MeshStandardMaterial({ color: 0xc4b5fd, emissive: 0x7c3aed, emissiveIntensity: 0.7, roughness: 0.2 }),
    ]

    // Deterministic golden-spiral 3D distribution
    const goldenAngle = Math.PI * (3 - Math.sqrt(5))
    for (let i = 0; i < count; i++) {
      const y = 1 - (i / (count - 1)) * 2
      const radiusAtY = Math.sqrt(Math.max(0, 1 - y * y))
      const theta = goldenAngle * i
      const r = 1.65 + (i % 3) * 0.32
      const pos = new THREE.Vector3(
        Math.cos(theta) * radiusAtY * r * 1.25,
        y * r * 0.78,
        Math.sin(theta) * radiusAtY * r,
      )
      positions.push(pos)

      const isHub = i === 0 || i === 3 || i === 7
      const nodeRadius = isHub ? 0.19 : 0.095 + (i % 3) * 0.025
      const mesh = new THREE.Mesh(
        new THREE.SphereGeometry(nodeRadius, 22, 22),
        sphereMats[isHub ? 2 : i % 3],
      )
      mesh.position.copy(pos)
      constellation.add(mesh)

      // Subtle translucent glow halo on hub nodes
      if (isHub) {
        const halo = new THREE.Mesh(
          new THREE.SphereGeometry(nodeRadius * 1.75, 18, 18),
          new THREE.MeshBasicMaterial({
            color: 0x93c5fd,
            transparent: true,
            opacity: 0.16,
          }),
        )
        halo.position.copy(pos)
        constellation.add(halo)
      }
    }

    // Connect nearby 3D spheres with glowing filaments
    const linePoints: number[] = []
    for (let i = 0; i < positions.length; i++) {
      for (let j = i + 1; j < positions.length; j++) {
        if (positions[i].distanceTo(positions[j]) < 2.25) {
          linePoints.push(
            positions[i].x, positions[i].y, positions[i].z,
            positions[j].x, positions[j].y, positions[j].z,
          )
        }
      }
    }
    const lineGeo = new THREE.BufferGeometry()
    lineGeo.setAttribute("position", new THREE.Float32BufferAttribute(linePoints, 3))
    const lineMat = new THREE.LineBasicMaterial({
      color: 0x818cf8,
      transparent: true,
      opacity: 0.34,
    })
    constellation.add(new THREE.LineSegments(lineGeo, lineMat))

    const handleResize = () => {
      if (!container) return
      const w = container.clientWidth || 360
      const h = container.clientHeight || 190
      camera.aspect = w / h
      camera.updateProjectionMatrix()
      renderer.setSize(w, h, false)
    }
    handleResize()
    const ro = new ResizeObserver(handleResize)
    ro.observe(container)

    let isDragging = false
    let lastX = 0
    let lastY = 0
    let rotY = 0
    let rotX = 0.15

    const onDown = (e: PointerEvent) => {
      isDragging = true
      lastX = e.clientX
      lastY = e.clientY
      renderer.domElement.setPointerCapture(e.pointerId)
    }
    const onMove = (e: PointerEvent) => {
      if (!isDragging) return
      rotY += (e.clientX - lastX) * 0.008
      rotX = Math.max(-0.9, Math.min(0.9, rotX + (e.clientY - lastY) * 0.008))
      lastX = e.clientX
      lastY = e.clientY
    }
    const onUp = (e: PointerEvent) => {
      isDragging = false
      try {
        renderer.domElement.releasePointerCapture(e.pointerId)
      } catch {
        // ignore
      }
    }

    renderer.domElement.style.cursor = "grab"
    renderer.domElement.addEventListener("pointerdown", onDown)
    renderer.domElement.addEventListener("pointermove", onMove)
    renderer.domElement.addEventListener("pointerup", onUp)

    let rafId = 0
    const animate = () => {
      rafId = requestAnimationFrame(animate)
      if (document.hidden) return
      if (!isDragging) rotY += 0.0038
      constellation.rotation.y += (rotY - constellation.rotation.y) * 0.1
      constellation.rotation.x += (rotX - constellation.rotation.x) * 0.1
      renderer.render(scene, camera)
    }
    rafId = requestAnimationFrame(animate)

    return () => {
      cancelAnimationFrame(rafId)
      ro.disconnect()
      renderer.domElement.removeEventListener("pointerdown", onDown)
      renderer.domElement.removeEventListener("pointermove", onMove)
      renderer.domElement.removeEventListener("pointerup", onUp)
      renderer.dispose()
    }
  }, [nodes.length])

  if (webglFailed) return null

  return (
    <section className="overflow-hidden rounded-2xl border border-indigo-500/30 bg-gradient-to-br from-[#141943] via-[#1a2258] to-[#0f1333] p-4 text-white shadow-[0_12px_28px_-12px_rgba(20,25,67,0.55)]">
      <div className="flex items-center justify-between gap-2">
        <div>
          <h2 className="text-sm font-semibold tracking-tight text-white">3D 知识星图</h2>
          <p className="text-[11px] text-indigo-200/75">
            拖拽旋转查看空间知识关联（{nodes.length || 14} 个活跃节点）
          </p>
        </div>
        <button
          type="button"
          onClick={onOpenFullGraph}
          className="rounded-lg border border-indigo-300/25 bg-white/10 px-2.5 py-1 text-[11px] font-medium text-indigo-100 transition-colors hover:bg-white/18"
        >
          全屏图谱 →
        </button>
      </div>
      <div ref={containerRef} className="mt-2 h-[185px] w-full select-none" />
    </section>
  )
}
