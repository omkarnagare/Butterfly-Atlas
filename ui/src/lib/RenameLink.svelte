<script>
  import { getTaxon } from './api.js';
  import { showToast } from './toast.svelte.js';
  import AddSpeciesDialog from './AddSpeciesDialog.svelte';

  /**
   * Rename… beside a custom species an update result names (custom species in their families, E7, E12): reads the
   * species, then opens the rename dialog, its name pre-filled with `suggested` when given. Once renamed, the button gives
   * way to "Renamed to …" (and a toast says so); a species that can't be read says why beside the button.
   */
  let { species, suggested = null } = $props();

  let taxon = $state(null);
  let busy = $state(false);
  let problem = $state('');
  let done = $state(null);
  let button = $state(null);

  async function open() {
    if (busy) return;
    busy = true;
    problem = '';
    try {
      taxon = await getTaxon(species.id);
    } catch (e) {
      problem = `${species.name} couldn’t be opened: ${e?.message ?? String(e)}`;
    } finally {
      busy = false;
    }
  }

  function renamed(detail) {
    taxon = null;
    done = detail.name;
    showToast(`Renamed to ${detail.name}.`);
  }
</script>

{#if done}
  <span class="muted">Renamed to <i class="bn">{done}</i>.</span>
{:else}
  <button class="btn ghost rl-btn" type="button" bind:this={button} aria-label="Rename {species.name}…" aria-disabled={busy} onclick={open}>Rename…</button>
  {#if problem}<span class="problem" role="alert">{problem}</span>{/if}
{/if}
{#if taxon}
  <AddSpeciesDialog {taxon} name={suggested ?? ''} onAdded={renamed} onClose={() => (taxon = null)} returnFocus={() => button} />
{/if}

<style>
  .rl-btn { padding: 4px 12px; font-size: 13px; border-radius: 99px; }
</style>
