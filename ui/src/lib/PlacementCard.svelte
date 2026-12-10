<script>
  import { tick } from 'svelte';
  import { applyPlacement, getPlacement, placementLater } from './api.js';
  import { refreshStatus, status, updateChanged } from './status.svelte.js';
  import { UPDATE_HREF } from './route.js';
  import { updateLine } from './updates.js';
  import PlaceGeneraDialog from './PlaceGeneraDialog.svelte';
  import { PAUSED, RUNNING, WAITING } from './states.js';

  /**
   * "Place your custom species" (custom species in their families, design §3.4, contract §6, §9): while any custom
   * species is still under Custom additions (`status.placement.pending`) and Later was not chosen in this run (`always`:
   * the update screen shows it after Later too). The card reads GET /api/placement for its words: "Place your custom
   * species in their families: 5 species, 40 photos. 1 new genus needs a subfamily." (details that can't be read say so,
   * with Try again, and Apply waits). **Apply** asks where the new genera go first (lib/PlaceGeneraDialog) when there
   * are any, then starts placing (kind `place`): the status follows the answer at once, and while it runs or waits the
   * card says how far it has got, with a link to the update screen (a pause has the paused card, a finish the "taxonomy
   * was updated" card, lib/UpdateCards). **Later** hides it until the app next opens. A refusal is said on the card (or in
   * the dialog); "nothing to place" reads the status again. The placement is read again when the status's count of
   * species waiting changes, and when Apply is refused for the new genera (`place_needed`, `bad_place`: custom species
   * added since), which are then asked. When the card's buttons go, focus goes to the page.
   */
  let { always = false } = $props();

  let info = $state(null);
  let failed = $state(false);
  let tries = $state(0);
  let busy = $state(false);
  let problem = $state('');
  let asking = $state(false);
  let applyButton = $state(null);

  let update = $derived(status.taxonomyUpdate);
  let placing = $derived(update?.kind === 'place' && [RUNNING, WAITING, PAUSED].includes(update.state));
  let offer = $derived(status.placement?.pending === true && (always || !status.placement.later) && !placing);

  // Read again when the status's count of species waiting changes (custom species added or deleted meanwhile).
  $effect(() => {
    tries;
    void status.placement?.species;
    if (!offer) return undefined;
    let cancelled = false;
    getPlacement()
      .then((answer) => {
        if (cancelled) return;
        info = answer;
        failed = false;
      })
      .catch(() => {
        if (!cancelled) failed = true;
      });
    return () => { cancelled = true; };
  });

  const num = (n) => n.toLocaleString();
  const speciesWords = (n) => `${num(n)} species`;
  const photoWords = (n) => (n === 1 ? '1 photo' : `${num(n)} photos`);
  const generaWords = (n) => (n === 1 ? '1 new genus needs a subfamily.' : `${num(n)} new genera need a subfamily.`);

  async function toPage() {
    await tick();
    document.querySelector('main')?.focus();
  }

  const PLACE_REFUSED = ['place_needed', 'bad_place'];

  /** Reads the placement again now (a failure keeps what was read). */
  async function reread() {
    try {
      info = await getPlacement();
      failed = false;
    } catch {
      // the refusal is said as it is; the list stays as it was
    }
  }

  /**
   * Starts placing with the new genera's places; a refusal is thrown for the card or the dialog to say. One about the
   * new genera (a genus not known when the placement was read) reads the placement again first, so the dialog asks it.
   */
  async function start(genera) {
    let answer;
    try {
      answer = await applyPlacement(genera);
    } catch (e) {
      if (e?.code === 'nothing_to_place') refreshStatus();
      if (PLACE_REFUSED.includes(e?.code)) await reread();
      throw e;
    }
    asking = false;
    updateChanged(answer);
    await toPage();
  }

  async function apply() {
    if (busy || !info) return;
    problem = '';
    if (info.newGenera?.length) {
      asking = true;
      return;
    }
    busy = true;
    try {
      await start([]);
    } catch (e) {
      // A new genus came along since the card read the placement: ask where it goes.
      if (PLACE_REFUSED.includes(e?.code) && info?.newGenera?.length) asking = true;
      else problem = e?.message ?? String(e);
    } finally {
      busy = false;
    }
  }

  async function later() {
    if (busy) return;
    busy = true;
    problem = '';
    try {
      await placementLater();
    } catch (e) {
      problem = `Later couldn’t be saved: ${e?.message ?? String(e)}`;
      return;
    } finally {
      busy = false;
    }
    status.placement = { ...status.placement, later: true };
    refreshStatus();
    if (!always) await toPage();
  }
</script>

{#if placing && update.state !== PAUSED}
  <section class="stop-card" aria-label="Placing your custom species">
    <div class="stops">
      <p><span>{updateLine(update)}</span> <a class="btn ghost" href={UPDATE_HREF}>See progress</a></p>
    </div>
  </section>
{:else if offer}
  <section class="stop-card" aria-label="Place your custom species">
    <div class="stops">
      <p>
        <span><b>Place your custom species in their families</b>{#if info}: {speciesWords(info.species)}, {photoWords(info.photos)}.{#if info.newGenera?.length}{' '}{generaWords(info.newGenera.length)}{/if}{:else if failed}
          — the details couldn’t be loaded.{:else}.{/if}
          They move from Custom additions into their genera, with their photos.</span>
        {#if failed && !info}<button class="btn ghost" type="button" onclick={() => (tries += 1)}>Try again</button>{/if}
        <button class="btn ghost" type="button" aria-disabled={busy} onclick={later}>Later</button>
        <button class="btn" type="button" bind:this={applyButton} aria-disabled={busy || !info} onclick={apply}>{busy ? 'Applying…' : 'Apply'}</button>
      </p>
      {#if problem}<p class="problem" role="alert">{problem}</p>{/if}
    </div>
  </section>
{/if}
{#if asking && info}
  <PlaceGeneraDialog genera={info.newGenera} onApply={start} onClose={() => (asking = false)} returnFocus={() => (applyButton?.isConnected ? applyButton : document.querySelector('main'))} />
{/if}
