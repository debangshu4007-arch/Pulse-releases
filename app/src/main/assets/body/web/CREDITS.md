# Pulse body renderer: credits

## Code
- **three.js** r170 (MIT) © 2010-2024 three.js authors, https://threejs.org. Bundled offline in `pulse-body.js`
  (core, GLTFLoader, RoomEnvironment, EffectComposer, RenderPass, UnrealBloomPass, ShaderPass, meshopt decoder).
  Licence texts are appended at the end of `pulse-body.js`.
- **meshoptimizer** decoder (MIT) © 2016-2024 Arseny Kapoulkine.
- Pulse renderer code (`body3d/web-src/main.js`, `shaders.js`) © Pulse.

## Model (`../pulse_body.glb`, unchanged in v0.8.3)
- **Écorché**, https://github.com/Charleeh/ecorche, CC BY-SA 4.0. It is built from:
  - **BodyParts3D**, © The Database Center for Life Science, CC BY 4.0 (brain and heart: CC BY-SA 2.1 JP).
  - **Z-Anatomy** by Gauthier Kervyn, CC BY-SA 4.0, https://www.z-anatomy.com/
- Adapted for Pulse: structures merged into one mesh per Pulse region (m_<REGION>, o_<ORGAN>), simplified and
  quantised (KHR_mesh_quantization). The adapted model is CC BY-SA 4.0 as well. Full notice:
  `assets/licenses/Ecorche-ATTRIBUTION.md`.

## Model evaluated, not used (2026-10-28)
- Grab3D "Human Muscles" (CC0, https://grab3d.com/models/anatomy/human-muscles/): a textured sculpt, but ONE mesh
  and ONE material (checked in the light GLB), so heat and tap can't map to regions without a re-segmentation.
  The Écorché is already the Z-Anatomy/BodyParts3D muscle set with named meshes, so it stays.
