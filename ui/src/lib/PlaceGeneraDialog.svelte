<script>
  import Dialog from './Dialog.svelte';
  import GenusPlace from './GenusPlace.svelte';

  /**
   * Apply's first step when custom species name genera not in the list (design E6, contract §6 `newGenera`): one group
   * per new genus, with its species, asking where it goes (lib/GenusPlace: its subfamily and tribe or Not sure; its
   * family first when it is not known, `family` null). Apply is aria-disabled until every genus has its place; chosen
   * before that, it says what is still to choose. `onApply([{ genus, familyId, subfamilyId, tribeId }])` is awaited: a
   * refusal it throws is said here and the dialog stays. While it is asked, Apply and Cancel wait.
   */
  let { genera, onApply, onClose, returnFocus = undefined } = $props();

  const uid = $props.id();
  let places = $state({});
  let error = $state('');
  let busy = $state(false);

  let missing = $derived(genera.map((g) => places[g.genus]?.missing ?? `Choose where the new genus ${g.genus} goes.`).find(Boolean) ?? '');

  const names = (species) => species.map((s) => (s.common ? `${s.name} (${s.common})` : s.name)).join(', ');

  function changed(genus, place) {
    const before = places[genus];
    places[genus] = place;
    if (before && (before.familyId !== place.familyId || before.subfamilyId !== place.subfamilyId || before.tribeId !== place.tribeId)) error = '';
  }

  async function apply() {
    if (busy) return;
    if (missing) {
      error = missing;
      return;
    }
    busy = true;
    error = '';
    try {
      await onApply(genera.map((g) => {
        const { familyId, subfamilyId, tribeId } = places[g.genus];
        return { genus: g.genus, familyId, subfamilyId, tribeId: tribeId ?? null };
      }));
    } catch (e) {
      error = e?.message ?? String(e);
    } finally {
      busy = false;
    }
  }

  function close() {
    if (!busy) onClose();
  }
</script>

<Dialog title={genera.length === 1 ? 'Where the new genus goes' : 'Where the new genera go'} onClose={close} {returnFocus}>
  <p class="muted">{genera.length === 1 ? 'This genus is' : 'These genera are'} not in the list. Choose where each goes:
    Butterfly Atlas adds it as a custom genus, and its species move into it.</p>
  <div class="pg-list">
    {#each genera as g (g.genus)}
      <div class="pg-genus" role="group" aria-labelledby="{uid}-{g.genus}">
        <h3 id="{uid}-{g.genus}" class="bn">{g.genus}</h3>
        <p class="muted pg-for">For {names(g.species)}</p>
        <GenusPlace genus={g.genus} family={g.family} askFamily={g.family === null} disabled={busy} onChange={(p) => changed(g.genus, p)} />
      </div>
    {/each}
  </div>
  {#if error}<p class="problem" role="alert">{error}</p>{/if}
  {#snippet actions()}
    <button class="btn ghost" type="button" aria-disabled={busy} onclick={close}>Cancel</button>
    <button class="btn" type="button" aria-disabled={busy || Boolean(missing)} onclick={apply}>{busy ? 'Applying…' : 'Apply'}</button>
  {/snippet}
</Dialog>

<style>
  .pg-list { display: grid; gap: 18px; max-height: min(60vh, 560px); overflow: auto; margin: 10px 0; }
  .pg-genus { display: grid; gap: 2px; }
  .pg-genus h3 { font: italic 500 19px var(--latin); }
  .pg-for { font-size: 13px; }
</style>
