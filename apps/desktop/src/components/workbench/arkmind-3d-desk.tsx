import { useEffect, useRef, useState } from "react"
import * as THREE from "three"

export type Desk3dTarget = "wiki" | "chat" | "todos" | "sources"

interface ArkMind3dDeskProps {
  wikiCount: number
  activeTodoCount: number
  sourceCount: number
  syncing?: boolean
  onSelectTarget: (target: Desk3dTarget) => void
}

interface TargetMeta {
  target: Desk3dTarget
  title: string
  subtitle: string
}

export function ArkMind3dDesk({
  wikiCount,
  activeTodoCount,
  sourceCount,
  syncing = false,
  onSelectTarget,
}: ArkMind3dDeskProps) {
  const containerRef = useRef<HTMLDivElement | null>(null)
  const onSelectRef = useRef(onSelectTarget)
  onSelectRef.current = onSelectTarget
  const syncingRef = useRef(syncing)
  syncingRef.current = syncing

  const [hovered, setHovered] = useState<TargetMeta | null>(null)
  const [webglFailed, setWebglFailed] = useState(false)

  useEffect(() => {
    const container = containerRef.current
    if (!container) return

    let renderer: THREE.WebGLRenderer
    try {
      renderer = new THREE.WebGLRenderer({ antialias: true, alpha: true, powerPreference: "high-performance" })
    } catch {
      setWebglFailed(true)
      return
    }

    const dpr = Math.min(window.devicePixelRatio || 1, 2)
    renderer.setPixelRatio(dpr)
    renderer.shadowMap.enabled = true
    renderer.shadowMap.type = THREE.PCFSoftShadowMap
    renderer.toneMapping = THREE.ACESFilmicToneMapping
    renderer.toneMappingExposure = 1.12
    container.innerHTML = ""
    container.appendChild(renderer.domElement)
    renderer.domElement.style.display = "block"
    renderer.domElement.style.width = "100%"
    renderer.domElement.style.height = "100%"

    const scene = new THREE.Scene()

    const camera = new THREE.PerspectiveCamera(34, 2.8, 0.1, 100)
    camera.position.set(0, 3.1, 7.6)
    camera.lookAt(0, 0.55, 0)

    // Studio Daylight Lighting
    const hemi = new THREE.HemisphereLight(0xfffdf7, 0xd8d3c8, 1.05)
    scene.add(hemi)

    const dirLight = new THREE.DirectionalLight(0xfff8ee, 1.45)
    dirLight.position.set(4.5, 8.5, 5.5)
    dirLight.castShadow = true
    dirLight.shadow.mapSize.set(1024, 1024)
    dirLight.shadow.camera.near = 1
    dirLight.shadow.camera.far = 24
    dirLight.shadow.camera.left = -5.5
    dirLight.shadow.camera.right = 5.5
    dirLight.shadow.camera.top = 4
    dirLight.shadow.camera.bottom = -4
    dirLight.shadow.bias = -0.0005
    scene.add(dirLight)

    const fillLight = new THREE.DirectionalLight(0xc7d2fe, 0.55)
    fillLight.position.set(-5, 3, -3)
    scene.add(fillLight)

    const orbPointLight = new THREE.PointLight(0x4f64ff, 1.3, 6)
    orbPointLight.position.set(-0.2, 1.2, 0.7)
    scene.add(orbPointLight)

    // Root turntable group
    const root = new THREE.Group()
    scene.add(root)

    // Soft shadow-receiving floor plane
    const floorMat = new THREE.ShadowMaterial({ opacity: 0.13 })
    const floor = new THREE.Mesh(new THREE.PlaneGeometry(18, 12), floorMat)
    floor.rotation.x = -Math.PI / 2
    floor.position.y = -0.01
    floor.receiveShadow = true
    root.add(floor)

    // Shared tactile materials (Walnut wood, Matte Indigo Clay, Warm Ivory, Brass)
    const woodMat = new THREE.MeshStandardMaterial({ color: 0xb98552, roughness: 0.62, metalness: 0.05 })
    const woodDarkMat = new THREE.MeshStandardMaterial({ color: 0x8f6239, roughness: 0.68, metalness: 0.05 })
    const indigoMat = new THREE.MeshStandardMaterial({ color: 0x3b4fe4, roughness: 0.42, metalness: 0.08 })
    const indigoDeepMat = new THREE.MeshStandardMaterial({ color: 0x2a39ad, roughness: 0.48, metalness: 0.1 })
    const creamMat = new THREE.MeshStandardMaterial({ color: 0xfaf7f0, roughness: 0.55, metalness: 0.02 })
    const slateMat = new THREE.MeshStandardMaterial({ color: 0xd9dce6, roughness: 0.6, metalness: 0.08 })
    const metalMat = new THREE.MeshStandardMaterial({ color: 0xcbd2e0, roughness: 0.3, metalness: 0.65 })
    const brassMat = new THREE.MeshStandardMaterial({ color: 0xe6b85c, roughness: 0.3, metalness: 0.7 })

    const interactiveGroups: Array<{ group: THREE.Group; meta: TargetMeta; baseY: number }> = []

    const tagGroup = (g: THREE.Group, target: Desk3dTarget) => {
      g.traverse((obj) => {
        obj.userData.target = target
      })
    }

    // =====================================================
    // 1. 3D MINIATURE BOOKSHELF (Wiki)
    // =====================================================
    const shelfGroup = new THREE.Group()
    shelfGroup.position.set(-2.45, 0, -0.25)
    shelfGroup.rotation.y = 0.32

    const backBoard = new THREE.Mesh(new THREE.BoxGeometry(1.52, 1.72, 0.08), indigoDeepMat)
    backBoard.position.set(0, 0.92, -0.24)
    backBoard.castShadow = true
    backBoard.receiveShadow = true
    shelfGroup.add(backBoard)

    // Outer wood frame (left, right, top, bottom)
    const sideGeo = new THREE.BoxGeometry(0.1, 1.76, 0.56)
    const leftSide = new THREE.Mesh(sideGeo, woodMat)
    leftSide.position.set(-0.74, 0.92, 0)
    leftSide.castShadow = true
    shelfGroup.add(leftSide)

    const rightSide = new THREE.Mesh(sideGeo, woodMat)
    rightSide.position.set(0.74, 0.92, 0)
    rightSide.castShadow = true
    shelfGroup.add(rightSide)

    const shelfPlankGeo = new THREE.BoxGeometry(1.56, 0.09, 0.56)
    for (const y of [0.08, 0.64, 1.2, 1.76]) {
      const plank = new THREE.Mesh(shelfPlankGeo, woodMat)
      plank.position.set(0, y, 0)
      plank.castShadow = true
      plank.receiveShadow = true
      shelfGroup.add(plank)
    }

    // Bottom indigo cabinet doors + brass knobs
    const doorGeo = new THREE.BoxGeometry(0.66, 0.48, 0.06)
    const leftDoor = new THREE.Mesh(doorGeo, indigoMat)
    leftDoor.position.set(-0.35, 0.36, 0.25)
    leftDoor.castShadow = true
    shelfGroup.add(leftDoor)

    const rightDoor = new THREE.Mesh(doorGeo, indigoMat)
    rightDoor.position.set(0.35, 0.36, 0.25)
    rightDoor.castShadow = true
    shelfGroup.add(rightDoor)

    const knobGeo = new THREE.SphereGeometry(0.035, 12, 12)
    for (const x of [-0.08, 0.08]) {
      const knob = new THREE.Mesh(knobGeo, brassMat)
      knob.position.set(x, 0.38, 0.3)
      shelfGroup.add(knob)
    }

    // Dynamic colorful 3D books on upper 2 shelves
    const bookColors = [0x3b82f6, 0x10b981, 0xf59e0b, 0xef4444, 0x6366f1, 0x14b8a6, 0xea580c, 0x8b5cf6]
    const totalBooks = Math.max(6, Math.min(14, Math.ceil(wikiCount / 3) + 6))
    for (let i = 0; i < totalBooks; i++) {
      const row = i < 7 ? 0 : 1
      const col = i % 7
      const h = 0.34 + (i % 3) * 0.06
      const w = 0.13 + (i % 2) * 0.03
      const mat = new THREE.MeshStandardMaterial({
        color: bookColors[i % bookColors.length],
        roughness: 0.48,
      })
      const book = new THREE.Mesh(new THREE.BoxGeometry(w, h, 0.36), mat)
      book.position.set(-0.56 + col * 0.185, (row === 0 ? 1.25 : 0.69) + h / 2, 0.02)
      if (col === 6 && row === 0) {
        book.rotation.z = -0.18
      }
      book.castShadow = true
      shelfGroup.add(book)
    }

    tagGroup(shelfGroup, "wiki")
    root.add(shelfGroup)
    interactiveGroups.push({
      group: shelfGroup,
      baseY: 0,
      meta: { target: "wiki", title: "3D Wiki 知识书架", subtitle: `已沉淀 ${wikiCount} 篇 Wiki · 点击浏览` },
    })

    // =====================================================
    // 2. 3D GLOWING CRYSTAL AI NEURAL ORB (AI 问答)
    // =====================================================
    const orbGroup = new THREE.Group()
    orbGroup.position.set(-0.45, 0, 0.55)

    const baseCyl = new THREE.Mesh(new THREE.CylinderGeometry(0.54, 0.62, 0.22, 32), indigoMat)
    baseCyl.position.y = 0.11
    baseCyl.castShadow = true
    baseCyl.receiveShadow = true
    orbGroup.add(baseCyl)

    const baseRing = new THREE.Mesh(new THREE.TorusGeometry(0.46, 0.035, 16, 40), brassMat)
    baseRing.rotation.x = Math.PI / 2
    baseRing.position.y = 0.22
    orbGroup.add(baseRing)

    const orbFloating = new THREE.Group()
    orbFloating.position.y = 0.92
    orbGroup.add(orbFloating)

    const crystalMat = new THREE.MeshPhysicalMaterial({
      color: 0x6c7eff,
      emissive: 0x2434b8,
      emissiveIntensity: 0.32,
      roughness: 0.12,
      metalness: 0.08,
      transmission: 0.52,
      thickness: 0.9,
      transparent: true,
      opacity: 0.92,
      clearcoat: 1.0,
      clearcoatRoughness: 0.08,
    })
    const crystalSphere = new THREE.Mesh(new THREE.SphereGeometry(0.58, 36, 36), crystalMat)
    crystalSphere.castShadow = true
    orbFloating.add(crystalSphere)

    const innerCore = new THREE.Mesh(
      new THREE.IcosahedronGeometry(0.24, 1),
      new THREE.MeshStandardMaterial({
        color: 0xe0e7ff,
        emissive: 0x818cf8,
        emissiveIntensity: 1.15,
        roughness: 0.2,
      }),
    )
    orbFloating.add(innerCore)

    const ring1 = new THREE.Mesh(
      new THREE.TorusGeometry(0.39, 0.022, 12, 48),
      new THREE.MeshStandardMaterial({ color: 0xc7d2fe, emissive: 0x6366f1, emissiveIntensity: 0.8 }),
    )
    ring1.rotation.x = 1.05
    orbFloating.add(ring1)

    const ring2 = new THREE.Mesh(
      new THREE.TorusGeometry(0.44, 0.018, 12, 48),
      new THREE.MeshStandardMaterial({ color: 0x93c5fd, emissive: 0x3b82f6, emissiveIntensity: 0.7 }),
    )
    ring2.rotation.y = 0.8
    ring2.rotation.x = -0.7
    orbFloating.add(ring2)

    tagGroup(orbGroup, "chat")
    root.add(orbGroup)
    interactiveGroups.push({
      group: orbGroup,
      baseY: 0,
      meta: { target: "chat", title: "3D AI 知识水晶球", subtitle: "点击进入知识库 AI 问答" },
    })

    // =====================================================
    // 3. 3D WOODEN TASK BOARD (今日待办)
    // =====================================================
    const boardGroup = new THREE.Group()
    boardGroup.position.set(1.25, 0, -0.25)
    boardGroup.rotation.y = -0.28

    // Metallic stand
    const standBase = new THREE.Mesh(new THREE.BoxGeometry(1.15, 0.08, 0.44), metalMat)
    standBase.position.set(0, 0.04, 0)
    standBase.castShadow = true
    boardGroup.add(standBase)

    for (const x of [-0.36, 0.36]) {
      const leg = new THREE.Mesh(new THREE.CylinderGeometry(0.035, 0.035, 0.36, 12), metalMat)
      leg.position.set(x, 0.22, 0)
      leg.castShadow = true
      boardGroup.add(leg)
    }

    // Wooden frame + inner slate panel
    const frame = new THREE.Mesh(new THREE.BoxGeometry(1.76, 1.24, 0.1), woodMat)
    frame.position.set(0, 0.96, 0)
    frame.castShadow = true
    boardGroup.add(frame)

    const boardFace = new THREE.Mesh(new THREE.BoxGeometry(1.58, 1.06, 0.115), slateMat)
    boardFace.position.set(0, 0.96, 0.005)
    boardGroup.add(boardFace)

    // Colorful 3D sticky notes reflecting active todos
    const notePalette = [0x6366f1, 0xf43f5e, 0xf59e0b, 0x10b981, 0x3b82f6, 0xea580c]
    const noteCount = Math.max(3, Math.min(6, activeTodoCount || 4))
    for (let i = 0; i < noteCount; i++) {
      const row = Math.floor(i / 3)
      const col = i % 3
      const noteMat = new THREE.MeshStandardMaterial({
        color: notePalette[i % notePalette.length],
        roughness: 0.45,
      })
      const note = new THREE.Mesh(new THREE.BoxGeometry(0.36, 0.32, 0.035), noteMat)
      note.position.set(-0.46 + col * 0.46, 1.18 - row * 0.42, 0.075)
      note.rotation.z = (i % 2 === 0 ? 1 : -1) * 0.04
      note.castShadow = true
      boardGroup.add(note)
    }

    tagGroup(boardGroup, "todos")
    root.add(boardGroup)
    interactiveGroups.push({
      group: boardGroup,
      baseY: 0,
      meta: {
        target: "todos",
        title: "3D 今日任务板",
        subtitle: `${activeTodoCount} 项待处理个人待办 · 点击查看`,
      },
    })

    // =====================================================
    // 4. 3D FLOATING INBOX & SYNC TRAY (资料与同步)
    // =====================================================
    const trayGroup = new THREE.Group()
    trayGroup.position.set(3.0, 0.16, 0.35)
    trayGroup.rotation.y = -0.35

    const trayBottom = new THREE.Mesh(new THREE.BoxGeometry(1.16, 0.14, 0.94), indigoDeepMat)
    trayBottom.position.y = 0.07
    trayBottom.castShadow = true
    trayGroup.add(trayBottom)

    const wallFB = new THREE.BoxGeometry(1.16, 0.24, 0.08)
    const wallLR = new THREE.BoxGeometry(0.08, 0.24, 0.94)
    const backW = new THREE.Mesh(wallFB, indigoMat)
    backW.position.set(0, 0.19, -0.43)
    trayGroup.add(backW)
    const frontW = new THREE.Mesh(new THREE.BoxGeometry(1.16, 0.16, 0.08), indigoMat)
    frontW.position.set(0, 0.15, 0.43)
    trayGroup.add(frontW)
    const leftW = new THREE.Mesh(wallLR, indigoMat)
    leftW.position.set(-0.54, 0.19, 0)
    trayGroup.add(leftW)
    const rightW = new THREE.Mesh(wallLR, indigoMat)
    rightW.position.set(0.54, 0.19, 0)
    trayGroup.add(rightW)

    // Stack of crisp paper sheets inside tray
    const paperStack = new THREE.Mesh(new THREE.BoxGeometry(0.92, 0.14, 0.72), creamMat)
    paperStack.position.set(0, 0.2, 0)
    trayGroup.add(paperStack)

    // Floating document card + 3 glowing sync orbs
    const floatingDoc = new THREE.Mesh(new THREE.BoxGeometry(0.46, 0.56, 0.03), creamMat)
    floatingDoc.position.set(0, 0.86, 0)
    floatingDoc.rotation.z = -0.12
    floatingDoc.castShadow = true
    trayGroup.add(floatingDoc)

    // Small decorative lines on floating doc
    const docBar = new THREE.Mesh(new THREE.BoxGeometry(0.28, 0.04, 0.04), woodDarkMat)
    docBar.position.set(0, 0.08, 0.01)
    floatingDoc.add(docBar)

    const syncOrb1 = new THREE.Mesh(
      new THREE.SphereGeometry(0.11, 20, 20),
      new THREE.MeshStandardMaterial({ color: 0x93c5fd, emissive: 0x3b82f6, emissiveIntensity: 0.65 }),
    )
    syncOrb1.position.set(-0.42, 0.96, 0.12)
    trayGroup.add(syncOrb1)

    const syncOrb2 = new THREE.Mesh(
      new THREE.SphereGeometry(0.095, 20, 20),
      new THREE.MeshStandardMaterial({ color: 0xfde68a, emissive: 0xf59e0b, emissiveIntensity: 0.75 }),
    )
    syncOrb2.position.set(0.42, 0.72, 0.18)
    trayGroup.add(syncOrb2)

    tagGroup(trayGroup, "sources")
    root.add(trayGroup)
    interactiveGroups.push({
      group: trayGroup,
      baseY: 0.16,
      meta: {
        target: "sources",
        title: "3D 资料收件托盘",
        subtitle: `已接入 ${sourceCount} 份资料 · 点击管理`,
      },
    })

    // Resize handling
    const handleResize = () => {
      if (!container) return
      const w = container.clientWidth || 720
      const h = container.clientHeight || 220
      camera.aspect = w / h
      camera.updateProjectionMatrix()
      renderer.setSize(w, h, false)
    }
    handleResize()
    const ro = new ResizeObserver(handleResize)
    ro.observe(container)

    // Pointer interaction (orbit drag + raycast hover & click)
    const raycaster = new THREE.Raycaster()
    const pointer = new THREE.Vector2(-99, -99)
    let isDragging = false
    let movedDistance = 0
    let lastX = 0
    let lastY = 0
    let targetRotY = 0
    let targetRotX = 0.04
    let currentRotY = 0
    let currentRotX = 0.04
    let hoveredTarget: Desk3dTarget | null = null

    const updatePointer = (clientX: number, clientY: number) => {
      const rect = renderer.domElement.getBoundingClientRect()
      pointer.x = ((clientX - rect.left) / rect.width) * 2 - 1
      pointer.y = -((clientY - rect.top) / rect.height) * 2 + 1
    }

    const onPointerDown = (e: PointerEvent) => {
      isDragging = true
      movedDistance = 0
      lastX = e.clientX
      lastY = e.clientY
      renderer.domElement.setPointerCapture(e.pointerId)
    }

    const onPointerMove = (e: PointerEvent) => {
      updatePointer(e.clientX, e.clientY)
      if (isDragging) {
        const dx = e.clientX - lastX
        const dy = e.clientY - lastY
        movedDistance += Math.abs(dx) + Math.abs(dy)
        targetRotY = Math.max(-0.55, Math.min(0.55, targetRotY + dx * 0.0055))
        targetRotX = Math.max(-0.18, Math.min(0.28, targetRotX + dy * 0.004))
        lastX = e.clientX
        lastY = e.clientY
      }
    }

    const onPointerUp = (e: PointerEvent) => {
      if (isDragging) {
        isDragging = false
        try {
          renderer.domElement.releasePointerCapture(e.pointerId)
        } catch {
          // ignore
        }
        if (movedDistance < 6 && hoveredTarget) {
          onSelectRef.current(hoveredTarget)
        }
      }
    }

    const onPointerLeave = () => {
      pointer.set(-99, -99)
      if (hoveredTarget !== null) {
        hoveredTarget = null
        setHovered(null)
        renderer.domElement.style.cursor = "grab"
      }
    }

    renderer.domElement.style.cursor = "grab"
    renderer.domElement.addEventListener("pointerdown", onPointerDown)
    renderer.domElement.addEventListener("pointermove", onPointerMove)
    renderer.domElement.addEventListener("pointerup", onPointerUp)
    renderer.domElement.addEventListener("pointerleave", onPointerLeave)

    // Animation loop (auto-pauses when tab/window hidden)
    let rafId = 0
    let startTime = performance.now()

    const animate = (now: number) => {
      rafId = requestAnimationFrame(animate)
      if (document.hidden) return

      const t = (now - startTime) * 0.001
      const speed = syncingRef.current ? 2.4 : 1.0

      // Smooth damped orbit rotation
      currentRotY += (targetRotY - currentRotY) * 0.08
      currentRotX += (targetRotX - currentRotX) * 0.08
      root.rotation.y = currentRotY + Math.sin(t * 0.35) * 0.025
      root.rotation.x = currentRotX

      // Idle 3D living animations
      orbFloating.position.y = 0.92 + Math.sin(t * 1.9) * 0.06
      innerCore.rotation.y = t * 0.9
      innerCore.rotation.x = t * 0.5
      ring1.rotation.z = t * 0.8
      ring2.rotation.z = -t * 0.65

      floatingDoc.position.y = 0.86 + Math.sin(t * 2.1 * speed) * 0.07
      floatingDoc.rotation.y = Math.sin(t * 0.9 * speed) * 0.25
      syncOrb1.position.y = 0.96 + Math.cos(t * 2.4 * speed) * 0.08
      syncOrb2.position.y = 0.72 + Math.sin(t * 2.8 * speed + 1.2) * 0.08

      // Raycast hover detection
      if (!isDragging && pointer.x > -2) {
        raycaster.setFromCamera(pointer, camera)
        const hits = raycaster.intersectObjects(root.children, true)
        let found: Desk3dTarget | null = null
        for (const h of hits) {
          const tgt = h.object.userData.target as Desk3dTarget | undefined
          if (tgt) {
            found = tgt
            break
          }
        }
        if (found !== hoveredTarget) {
          hoveredTarget = found
          renderer.domElement.style.cursor = found ? "pointer" : "grab"
          const match = interactiveGroups.find((g) => g.meta.target === found)
          setHovered(match ? match.meta : null)
        }
      }

      // Smooth hover lift on targeted 3D object
      for (const item of interactiveGroups) {
        const isHov = item.meta.target === hoveredTarget
        const wantY = item.baseY + (isHov ? 0.14 : 0)
        const wantScale = isHov ? 1.045 : 1.0
        item.group.position.y += (wantY - item.group.position.y) * 0.14
        const s = item.group.scale.x + (wantScale - item.group.scale.x) * 0.14
        item.group.scale.set(s, s, s)
      }

      renderer.render(scene, camera)
    }

    rafId = requestAnimationFrame(animate)

    return () => {
      cancelAnimationFrame(rafId)
      ro.disconnect()
      renderer.domElement.removeEventListener("pointerdown", onPointerDown)
      renderer.domElement.removeEventListener("pointermove", onPointerMove)
      renderer.domElement.removeEventListener("pointerup", onPointerUp)
      renderer.domElement.removeEventListener("pointerleave", onPointerLeave)
      renderer.dispose()
    }
  }, [wikiCount, activeTodoCount, sourceCount])

  if (webglFailed) {
    return null
  }

  return (
    <div className="surface-25d relative overflow-hidden rounded-2xl">
      <div
        ref={containerRef}
        className="h-[215px] w-full select-none sm:h-[235px]"
        aria-label="ArkMind 3D 立体知识工作台"
      />

      {/* Subtle corner hint */}
      <div className="pointer-events-none absolute top-3 left-3.5 flex items-center gap-1.5 rounded-full border border-border/70 bg-card/85 px-2.5 py-1 text-[11px] font-medium text-muted-foreground backdrop-blur-xs">
        <span className="h-1.5 w-1.5 rounded-full bg-primary" />
        <span>3D 知识工作台 · 可拖拽旋转 / 点击立体物件直达</span>
      </div>

      {/* Live hover tooltip */}
      {hovered && (
        <div className="pointer-events-none absolute bottom-3 left-1/2 -translate-x-1/2 rounded-full border border-primary/30 bg-card/95 px-3.5 py-1.5 text-xs shadow-md backdrop-blur-xs">
          <span className="font-semibold text-foreground">{hovered.title}</span>
          <span className="mx-1.5 text-muted-foreground">·</span>
          <span className="text-primary">{hovered.subtitle}</span>
        </div>
      )}
    </div>
  )
}
