<script>
  import { onMount, untrack } from 'svelte';
  import Dialog from './Dialog.svelte';
  import GenusPlace from './GenusPlace.svelte';
  import { addCustomSpecies, checkCustomName, renameCustomSpecies } from './api.js';
  import { hrefFor } from './route.js';

  /**
   * Add a species the list doesn't have (Phase 5a contract §4; custom species in their families, design §3.2): the
   * Scientific name first, then the Common name. The name is checked as it is typed (250 ms after the last key; an
   * answer to older text is dropped); a blocked name shows the server's message and, when it names a species,
   * **Open it**. An ok answer says where the species goes (`placement`): "Goes under: Nymphalidae › … › Neptis" for a
   * genus in the list; for a new genus "Athymodes is a new genus." and where it goes is asked (lib/GenusPlace: the
   * family, then subfamily, tribe or Not sure; the family alone while the library's custom species are still under
   * Custom additions, `unplaced`). Add is aria-disabled until the name is ok and, for a new genus, all of that is
   * chosen; the server's refusal of the place (`place_needed`, `bad_place`) is shown as it says it, and the name checked
   * again. `name` pre-fills the scientific name (from the species picker, or "Genus " on a genus page); `familyId` and
   * `subfamilyId` pre-set the new genus' place (from the page). On success `onAdded(detail)` gets the new TaxonDetail.
   * Add (or Enter) before the name has an answer, or after a check failed, checks it at once and then goes on or shows
   * the answer. While a save is on its way the fields are read-only and a second submit does nothing.
   * With `taxon` (a custom species' TaxonDetail) it renames it instead (a new genus starts from its family; `name`, when
   * given, is the name suggested, as from an update's result), and `onAdded(detail)` gets the species as renamed. While a save is on its way the dialog can't be closed.
   */
  let {
    name: initial = '', taxon = null, familyId = null, subfamilyId = null, onAdded, onClose, returnFocus = undefined,
  } = $props();

  const DELAY = 250;
  const uid = $props.id();
  // What the dialog opened with: renaming or adding, and the text it starts from.
  const renaming = untrack(() => taxon !== null);
  const startFamily = untrack(() => (renaming ? taxon.familyId ?? null : familyId));
  const startSubfamily = untrack(() => (renaming ? null : subfamilyId));

  let name = $state(untrack(() => (renaming ? initial || taxon.name : initial)));
  let common = $state(untrack(() => (renaming ? taxon.common ?? '' : '')));
  // The check's answer and the text it was for (`for`); null while there is none (empty, waiting, asking or failed).
  let check = $state(null);
  // The text whose check failed (offline…): Add stays usable to ask again.
  let failedFor = $state(null);
  let error = $state('');
  let blocked = $state(null);
  let busy = $state(false);
  // Where the new genus goes, as GenusPlace has it (null until it has said).
  let place = $state(null);
  let nameInput = $state(null);
  let timer;
  let controller;

  let nameOk = $derived(check?.ok === true && check.for === name.trim());
  let placement = $derived(nameOk ? check.placement ?? null : null);
  let newGenus = $derived(placement?.newGenus === true);
  let unplaced = $derived(placement?.unplaced === true);
  // Renaming: something must differ from the species as it is.
  let changed = $derived(!renaming || (nameOk && (check.name !== taxon.name || common.trim() !== (taxon.common ?? ''))));
  let retry = $derived(failedFor !== null && failedFor === name.trim());
  let placed = $derived(!newGenus || (place !== null && !place.missing));
  let ready = $derived(((nameOk && changed && placed) || retry) && !busy);

  function stopChecking() {
    clearTimeout(timer);
    controller?.abort();
  }

  /** Asks about the text now in the field; an answer for older text is dropped. */
  async function ask(text) {
    controller = new AbortController();
    failedFor = null;
    try {
      const answer = await checkCustomName(text, { id: renaming ? taxon.id : undefined, signal: controller.signal });
      if (text !== name.trim()) return;
      if (answer.placement?.genus !== check?.placement?.genus) place = null;
      check = { ...answer, for: text };
      blocked = answer.ok ? null : answer;
    } catch (e) {
      if (e?.name === 'AbortError' || text !== name.trim()) return;
      check = null;
      failedFor = text;
      error = e.message;
    }
  }

  function schedule(now = false) {
    stopChecking();
    check = null;
    failedFor = null;
    blocked = null;
    const text = name.trim();
    if (!text) return;
    if (now) ask(text);
    else timer = setTimeout(() => ask(text), DELAY);
  }

  function onNameInput(event) {
    name = event.currentTarget.value;
    error = '';
    schedule();
  }

  // A genus alone ("Danaus ", from a genus page) waits for the species to be typed: it is not checked yet, and the
  // caret starts after it.
  const genusOnly = (text) => /^\S+\s+$/.test(text);

  onMount(() => {
    if (name.trim() && !genusOnly(name)) schedule(true);
    if (!renaming && initial && document.activeElement === nameInput) nameInput.setSelectionRange(name.length, name.length);
    return stopChecking;
  });

  /** The fields sent: the place only for a new genus (the family alone while unplaced). */
  function fields(text, commonName) {
    const base = { name: text, common: commonName };
    if (!newGenus) return base;
    if (unplaced) return { ...base, familyId: place.familyId };
    return { ...base, familyId: place.familyId, subfamilyId: place.subfamilyId, tribeId: place.tribeId ?? null };
  }

  async function save(event) {
    event.preventDefault();
    if (busy) return;
    const typed = name.trim();
    if (!typed) return;
    busy = true;
    error = '';
    // No answer yet for this text (typed just now, or the check failed): ask now, then go on or show the answer.
    if (check?.for !== typed) {
      stopChecking();
      await ask(typed);
    }
    if (!nameOk || !changed) {
      busy = false;
      return;
    }
    if (!placed) {
      busy = false;
      error = place?.missing || `Choose where the new genus ${placement.genus} goes.`;
      return;
    }
    const text = check.name;
    const commonName = common.trim() || null;
    let detail;
    try {
      detail = renaming ? await renameCustomSpecies(taxon.id, fields(text, commonName)) : await addCustomSpecies(fields(text, commonName));
    } catch (e) {
      busy = false;
      if (e?.code === 'in_list' || e?.code === 'name_exists') {
        check = { ok: false, code: e.code, message: e.message, taxon: e.taxon, for: name.trim() };
        blocked = check;
      } else {
        error = e.message;
        // Where it goes was refused (the library's species were placed meanwhile, or a list changed): ask again.
        if (e?.code === 'place_needed' || e?.code === 'bad_place') ask(name.trim());
      }
      return;
    }
    try {
      await onAdded(detail);
    } finally {
      busy = false;
    }
  }

  // A choice made clears what was said about the place; the lists arriving do not.
  function placeChanged(next) {
    const moved = place && (next.familyId !== place.familyId || next.subfamilyId !== place.subfamilyId || next.tribeId !== place.tribeId);
    place = next;
    if (moved) error = '';
  }

  function close() {
    if (!busy) onClose();
  }
</script>

<Dialog title={renaming ? 'Rename species' : 'Add a species'} onClose={close} {returnFocus}>
  <form class="as-form" onsubmit={save} novalidate>
    <label class="lbl2" for="{uid}-name">Scientific name</label>
    <input class="field bn" id="{uid}-name" bind:this={nameInput} value={name} oninput={onNameInput} data-autofocus maxlength="200" readonly={busy}
           autocomplete="off" spellcheck="false" placeholder="Genus and species (subspecies optional), e.g. Neptis sankara" aria-describedby="{uid}-check" />
    <div id="{uid}-check" role="status" class="as-check">
      {#if blocked}
        <p class="problem">{blocked.message}{#if blocked.taxon}{' '}<a href={hrefFor({ ...blocked.taxon, rank: 'species' })} onclick={onClose}>Open it</a>{/if}</p>
      {:else if nameOk}
        {#if check.name !== name.trim()}<p class="muted">It will be saved as <i class="bn">{check.name}</i>.</p>{/if}
        {#if newGenus}
          <p class="as-under"><i class="bn">{placement.genus}</i> is a new genus. {unplaced ? 'Choose its family.' : 'Choose where it goes.'}</p>
        {:else if unplaced}
          <p class="as-under">Goes under: Custom additions, until you place your custom species in their families.</p>
        {:else if placement?.path?.length}
          <p class="as-under">Goes under: {#each placement.path as crumb, k (crumb.id)}{k ? ' › ' : ''}<span class:bn={crumb.rank === 'genus'}>{crumb.name}</span>{/each}</p>
        {/if}
      {/if}
    </div>
    {#if newGenus}
      {#key placement.genus}
        <GenusPlace genus={placement.genus} askFamily familyOnly={unplaced} familyId={startFamily} subfamilyId={startSubfamily} disabled={busy}
                    onChange={placeChanged} />
      {/key}
    {/if}
    <label class="lbl2" for="{uid}-common">Common name <span class="muted">(optional)</span></label>
    <input class="field" id="{uid}-common" bind:value={common} readonly={busy} maxlength="100" autocomplete="off" oninput={() => (error = '')} />
    {#if error}<p class="problem" role="alert">{error}</p>{/if}
    <div class="dlg-f">
      <button class="btn ghost" type="button" aria-disabled={busy} onclick={close}>Cancel</button>
      <button class="btn" type="submit" aria-disabled={!ready}>
        {#if busy}{renaming ? 'Renaming…' : 'Adding…'}{:else}{renaming ? 'Rename' : 'Add'}{/if}
      </button>
    </div>
  </form>
</Dialog>

<style>
  .as-form { display: grid; gap: 8px; }
  .as-form .lbl2 { margin: 6px 0 0; }
  /* always rendered (a live region hidden with display: none may not be announced when text appears); empty, it takes no room */
  .as-check:empty { margin-top: -8px; }
  .as-check { display: grid; gap: 4px; }
  .as-check .muted, .as-under { font-size: 13px; }
  .field.bn { font-family: var(--latin); font-style: italic; }
  .field.bn::placeholder { font-family: var(--body); font-style: normal; }
</style>
