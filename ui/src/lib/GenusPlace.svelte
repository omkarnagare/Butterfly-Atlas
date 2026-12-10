<script>
  import { tick, untrack } from 'svelte';
  import { getChildren } from './api.js';
  import { famStyle } from './families.js';

  /**
   * Where a new genus goes (custom species in their families, design E2, E6): its family (asked with `askFamily`, else
   * `family` is shown), then that family's subfamily when it has any, then that subfamily's tribe or "Not sure" when it
   * has tribes. `familyOnly` (a library whose custom species are still under Custom additions) asks the family alone.
   * `familyId` and `subfamilyId` choose those set before (from the page, or the species being renamed). Every change
   * goes to `onChange({ familyId, subfamilyId, tribeId, missing })`: `tribeId` is undefined until a tribe or Not sure
   * (null) is chosen, and null when there is no tribe to choose; `missing` says what is still to choose ('' when
   * nothing). Each list is read when it is needed; one that can't be read says why, with Retry.
   */
  let {
    genus, family = null, askFamily = false, familyOnly = false, familyId: startFamily = null, subfamilyId: startSubfamily = null,
    disabled = false, onChange,
  } = $props();

  const GROUP = 'G:butterflies';
  const uid = $props.id();

  let familyId = $state(untrack(() => startFamily ?? family?.id ?? null));
  let subfamilyId = $state(untrack(() => startSubfamily));
  let tribeId = $state(undefined);
  // Each list: its items once read (null until then), and why it couldn't be read.
  // `retrying`: Retry was chosen and has no answer yet (its problem and button stay, so focus stays with it).
  const EMPTY_LIST = { items: null, error: '', retrying: false };
  let families = $state({ ...EMPTY_LIST });
  let subfamilies = $state({ ...EMPTY_LIST });
  let tribes = $state({ ...EMPTY_LIST });
  let tries = $state({ families: 0, subfamilies: 0, tribes: 0 });
  let box = $state(null);

  /**
   * Reads one list. Asked again by Retry, it keeps the problem shown ("Retrying…") until the answer; once the list is
   * there, focus goes to its first choice.
   */
  function read(id, rank, which, get, set) {
    let cancelled = false;
    const again = untrack(() => get().error !== '');
    set(again ? { ...untrack(get), retrying: true } : { ...EMPTY_LIST });
    getChildren(id)
      .then(async (list) => {
        if (cancelled) return;
        set({ items: list.filter((child) => child.rank === rank), error: '', retrying: false });
        if (again) {
          await tick();
          box?.querySelector(`[data-list="${which}"] input`)?.focus();
        }
      })
      .catch((e) => {
        if (!cancelled) set({ items: null, error: e?.message ?? String(e), retrying: false });
      });
    return () => { cancelled = true; };
  }

  $effect(() => {
    tries.families;
    if (askFamily) return read(GROUP, 'family', 'families', () => families, (v) => (families = v));
    return undefined;
  });

  $effect(() => {
    tries.subfamilies;
    const id = familyId;
    if (!id || familyOnly) {
      subfamilies = { ...EMPTY_LIST };
      return undefined;
    }
    return read(id, 'subfamily', 'subfamilies', () => subfamilies, (v) => (subfamilies = v));
  });

  $effect(() => {
    tries.tribes;
    const id = subfamilyId;
    if (!id || familyOnly) {
      tribes = { ...EMPTY_LIST };
      return undefined;
    }
    return read(id, 'tribe', 'tribes', () => tribes, (v) => (tribes = v));
  });

  // A subfamily set before that is not in its family's list is not kept.
  $effect(() => {
    const items = subfamilies.items;
    if (items && subfamilyId && !items.some((s) => s.id === subfamilyId)) untrack(() => { subfamilyId = null; });
  });

  let missing = $derived.by(() => {
    if (!familyId) return `Choose the family for the new genus ${genus}.`;
    if (familyOnly) return '';
    if (subfamilies.error) return 'The subfamilies couldn’t be loaded. Choose Retry.';
    if (!subfamilies.items) return 'Loading the subfamilies…';
    if (!subfamilies.items.length) return '';
    if (!subfamilyId) return `Choose the subfamily for the new genus ${genus}.`;
    if (tribes.error) return 'The tribes couldn’t be loaded. Choose Retry.';
    if (!tribes.items) return 'Loading the tribes…';
    if (tribes.items.length && tribeId === undefined) return `Choose the tribe for the new genus ${genus}, or Not sure.`;
    return '';
  });

  // No subfamily, or no tribe, to choose: the id sent is null.
  let none = $derived(familyOnly || (familyId !== null && subfamilies.items?.length === 0));
  let place = $derived({
    familyId,
    subfamilyId: none ? null : subfamilyId,
    tribeId: none || tribes.items?.length === 0 ? null : tribeId,
    missing,
  });

  $effect(() => {
    const now = { ...place };
    untrack(() => onChange?.(now));
  });

  function chooseFamily(id) {
    if (id === familyId) return;
    familyId = id;
    subfamilyId = null;
    tribeId = undefined;
  }

  function chooseSubfamily(id) {
    if (id === subfamilyId) return;
    subfamilyId = id;
    tribeId = undefined;
  }

  // Each radio's name is the taxon's (and its common name), said in full: its value is only the id.
  const label = (taxon) => (taxon.common ? `${taxon.name}, ${taxon.common}` : taxon.name);

  const guard = (event) => { if (disabled) event.preventDefault(); };
</script>

{#snippet problem(what, list, which)}
  <p class="problem" role="alert">The {what} couldn’t be loaded: {list.error}</p>
  <button class="btn ghost gp-retry" type="button" aria-disabled={list.retrying}
          onclick={() => { if (!list.retrying) tries[which] += 1; }}>{list.retrying ? 'Retrying…' : 'Retry'}</button>
{/snippet}

<div class="gp" bind:this={box}>
  {#if askFamily}
    <fieldset class="ropt-set gp-fams" data-list="families">
      <legend class="lbl2">Family</legend>
      {#each families.items ?? [] as f (f.id)}
        <label class="ropt" style={famStyle(f.name)}>
          <input type="radio" name="{uid}-family" value={f.id} aria-label={label(f)} checked={familyId === f.id} aria-disabled={disabled || undefined}
                 onclick={guard} onchange={() => chooseFamily(f.id)} />
          <span>{f.name}</span>{#if f.common}<span class="muted gp-cn">{f.common}</span>{/if}
        </label>
      {:else}
        {#if families.error}{@render problem('families', families, 'families')}
        {:else}<p class="muted" role="status">Loading the families…</p>{/if}
      {/each}
    </fieldset>
  {:else if family}
    <p class="gp-fam" style={famStyle(family.name)}><span class="lbl2">Family</span> <span class="gp-dot" aria-hidden="true"></span>{family.name}</p>
  {/if}
  {#if familyId && !familyOnly}
    {#if subfamilies.error}
      {@render problem('subfamilies', subfamilies, 'subfamilies')}
    {:else if subfamilies.items?.length}
      <fieldset class="ropt-set" data-list="subfamilies">
        <legend class="lbl2">Subfamily</legend>
        {#each subfamilies.items as s (s.id)}
          <label class="ropt">
            <input type="radio" name="{uid}-subfamily" value={s.id} aria-label={label(s)} checked={subfamilyId === s.id} aria-disabled={disabled || undefined}
                   onclick={guard} onchange={() => chooseSubfamily(s.id)} />
            <span>{s.name}</span>{#if s.common}<span class="muted gp-cn">{s.common}</span>{/if}
          </label>
        {/each}
      </fieldset>
    {/if}
    {#if subfamilyId && subfamilies.items?.length}
      {#if tribes.error}
        {@render problem('tribes', tribes, 'tribes')}
      {:else if tribes.items?.length}
        <fieldset class="ropt-set" data-list="tribes">
          <legend class="lbl2">Tribe</legend>
          {#each tribes.items as t (t.id)}
            <label class="ropt">
              <input type="radio" name="{uid}-tribe" value={t.id} aria-label={label(t)} checked={tribeId === t.id} aria-disabled={disabled || undefined}
                     onclick={guard} onchange={() => (tribeId = t.id)} />
              <span>{t.name}</span>
            </label>
          {/each}
          <label class="ropt">
            <input type="radio" name="{uid}-tribe" value="" aria-label="Not sure, directly under the subfamily" checked={tribeId === null} aria-disabled={disabled || undefined}
                   onclick={guard} onchange={() => (tribeId = null)} />
            <span>Not sure</span><span class="muted gp-cn">directly under the subfamily</span>
          </label>
        </fieldset>
      {/if}
    {/if}
  {/if}
</div>

<style>
  .gp { display: grid; gap: 8px; }
  .gp legend { padding: 0; margin: 6px 0 0; }
  .gp-fams .ropt input:checked { border-color: var(--fam); }
  .gp-fams .ropt::before, .gp-dot { content: ''; width: 10px; height: 10px; border-radius: 50%; background: var(--fam); flex: 0 0 auto; order: 1; }
  .gp-fams .ropt span { order: 2; }
  .gp-cn { font-weight: 400; font-size: 13px; }
  .gp-fam { display: flex; align-items: center; gap: 8px; margin: 6px 0 0; }
  .gp-fam .lbl2 { margin: 0 4px 0 0; }
  .gp-retry { justify-self: start; }
</style>
