import { fireEvent, render, screen, within } from '@testing-library/svelte';
import { beforeEach, expect, test, vi } from 'vitest';
import UpdateResult from './UpdateResult.svelte';
import { checkCustomName, getStatus, getTaxon, renameCustomSpecies } from './api.js';
import { toast } from './toast.svelte.js';

vi.mock('./api.js', () => ({
  getTaxon: vi.fn(), checkCustomName: vi.fn(), renameCustomSpecies: vi.fn(), getChildren: vi.fn(),
  mergeCustomMatch: vi.fn(), declineCustomMatch: vi.fn(), getStatus: vi.fn(),
}));

beforeEach(() => {
  vi.resetAllMocks();
  getStatus.mockImplementation(() => new Promise(() => {}));
});

const ref = (id, name, common = null) => ({ id, name, common });
const crumb = (id, rank, name) => ({ id, rank, name, common: null });
const empty = { photos: 0, moved: 0, keptFolders: [], notRemoved: [], leftBehind: [], splits: [], matches: [], notes: [] };
const custom = (over) => ({
  id: 'U9', rank: 'species', name: 'Papilio agenor polymnestor', common: null, family: 'Papilionidae', familyId: 'A2', source: 'manual',
  active: true, path: [], ...over,
});

test('placing: how many species were placed, and each new genus with where it went, linked', () => {
  render(UpdateResult, { result: { ...empty, placed: {
    species: 5, newGenera: [{ genus: ref('U7', 'Athymodes'), under: [crumb('A1', 'family', 'Nymphalidae'), crumb('A40', 'subfamily', 'Limenitidinae')] }],
  } } });
  const section = screen.getByRole('region', { name: 'Placed in their families' });
  expect(section.textContent).toContain('5 species placed in their families.');
  const item = within(section).getByRole('listitem');
  expect(item.textContent.replace(/\s+/g, ' ').trim()).toBe('New genus Athymodes in Nymphalidae › Limenitidinae');
  expect(within(item).getByRole('link', { name: 'Athymodes' }).getAttribute('href')).toBe('#/explore/U7');
});

test('a genus no longer in the list, a custom genus folded in, and one kept apart from an official one in another family', () => {
  render(UpdateResult, { result: {
    ...empty,
    genusGone: [{ genus: ref('A60', 'Athyma'), species: [ref('U3', 'Athyma nana'), ref('U4', 'Athyma rex', 'King')] }],
    foldedIn: [{ genus: ref('U7', 'Athymodes'), into: ref('A99', 'Athymodes'), species: [ref('U8', 'Athymodes alba')] }],
    genusClash: [{ genus: ref('U11', 'Zemeros'), official: ref('A120', 'Zemeros'), family: 'Riodinidae' }],
  } });

  const gone = screen.getByRole('region', { name: 'Genera no longer in the list' });
  expect(gone.textContent.replace(/\s+/g, ' ')).toContain('Athyma is no longer in the list. Your custom species stay in it, shown and counted, until you rename them:');
  expect(within(gone).getByRole('link', { name: 'Athyma' }).getAttribute('href')).toBe('#/explore/A60');
  expect(within(gone).getAllByRole('listitem').map((li) => within(li).getByRole('link').getAttribute('href'))).toEqual(['#/species/U3', '#/species/U4']);
  expect(within(gone).getAllByRole('button').map((b) => b.getAttribute('aria-label'))).toEqual(['Rename Athyma nana…', 'Rename Athyma rex…']);

  const folded = screen.getByRole('region', { name: 'Custom genera now in the list' });
  expect(folded.textContent.replace(/\s+/g, ' ')).toContain('Your custom genus Athymodes is now in the list: its species moved into the official Athymodes.');
  expect(within(folded).getByRole('link', { name: 'Athymodes alba' }).getAttribute('href')).toBe('#/species/U8');

  const clash = screen.getByRole('region', { name: 'Genera with the same name' });
  expect(clash.textContent.replace(/\s+/g, ' ')).toContain('Your custom genus Zemeros stays where it is: the new official Zemeros is in Riodinidae.');
  expect(within(clash).getAllByRole('link').map((a) => a.getAttribute('href'))).toEqual(['#/explore/U11', '#/explore/A120']);
});

test('a subspecies whose species was renamed or moved: Rename… opens the rename dialog with the suggested name', async () => {
  getTaxon.mockResolvedValue(custom());
  checkCustomName.mockImplementation(async (name) => ({ ok: true, name, placement: { genus: 'Achillides', newGenus: false, path: [crumb('A2', 'family', 'Papilionidae'), crumb('A95', 'genus', 'Achillides')] } }));
  renameCustomSpecies.mockResolvedValue(custom({ name: 'Achillides agenor polymnestor' }));
  render(UpdateResult, { result: { ...empty, subspeciesToRename: [{ custom: ref('U9', 'Papilio agenor polymnestor'), species: ref('A91', 'Achillides agenor'), suggested: 'Achillides agenor polymnestor' }] } });

  const section = screen.getByRole('region', { name: 'Subspecies to rename' });
  expect(section.textContent.replace(/\s+/g, ' ')).toContain('Papilio agenor polymnestor — its species is now Achillides agenor.');
  const rename = within(section).getByRole('button', { name: 'Rename Papilio agenor polymnestor…' });
  await fireEvent.click(rename);
  expect(getTaxon).toHaveBeenCalledWith('U9');
  const dialog = await screen.findByRole('dialog', { name: 'Rename species' });
  expect(within(dialog).getByRole('textbox', { name: 'Scientific name' }).value).toBe('Achillides agenor polymnestor');
  const go = within(dialog).getByRole('button', { name: 'Rename' });
  await vi.waitFor(() => expect(go.getAttribute('aria-disabled')).toBe('false'));
  await fireEvent.click(go);
  expect(renameCustomSpecies).toHaveBeenCalledWith('U9', { name: 'Achillides agenor polymnestor', common: null });
  await vi.waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
  expect(toast.message).toBe('Renamed to Achillides agenor polymnestor.');
  expect(section.textContent.replace(/\s+/g, ' ')).toContain('Renamed to Achillides agenor polymnestor.');
  expect(within(section).queryByRole('button', { name: /Rename/ })).toBeNull();
});

test('a species that can\'t be opened for renaming says why beside its Rename…', async () => {
  getTaxon.mockRejectedValue(new Error('No such species.'));
  render(UpdateResult, { result: { ...empty, genusGone: [{ genus: ref('A60', 'Athyma'), species: [ref('U3', 'Athyma nana')] }] } });
  await fireEvent.click(screen.getByRole('button', { name: 'Rename Athyma nana…' }));
  expect((await screen.findByRole('alert')).textContent).toBe('Athyma nana couldn’t be opened: No such species.');
  expect(screen.queryByRole('dialog')).toBeNull();
});

test('an older result without these lists shows none of them', () => {
  const { container } = render(UpdateResult, { result: empty });
  expect(container.querySelector('section')).toBeNull();
});
