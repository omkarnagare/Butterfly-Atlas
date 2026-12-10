import { fireEvent, render, screen, within } from '@testing-library/svelte';
import { beforeEach, expect, test, vi } from 'vitest';
import GenusPlace from './GenusPlace.svelte';
import { getChildren } from './api.js';

vi.mock('./api.js', () => ({ getChildren: vi.fn() }));

const card = (id, rank, name, common = null) => ({ id, rank, name, common, family: name, species: { got: 0, total: 1 } });
const additions = { id: 'U:butterflies', rank: 'additions', name: 'Custom additions', common: null, family: null, species: { got: 1, total: 1 } };
const children = {
  'G:butterflies': [card('A1', 'family', 'Nymphalidae', 'Brush-footed Butterflies'), card('A2', 'family', 'Riodinidae'), additions],
  A1: [card('A40', 'subfamily', 'Limenitidinae'), card('A50', 'subfamily', 'Danainae')],
  A2: [card('A70', 'genus', 'Abisara')],
  A40: [card('A41', 'tribe', 'Neptini'), card('A42', 'tribe', 'Limenitidini'), card('A60', 'genus', 'Athyma')],
  A50: [card('A51', 'genus', 'Danaus')],
};

beforeEach(() => {
  vi.resetAllMocks();
  getChildren.mockImplementation(async (id) => children[id] ?? []);
});

const last = (onChange) => onChange.mock.calls.at(-1)[0];

test('asks the family, then its subfamily, then the tribe or Not sure, saying what is still to choose', async () => {
  const onChange = vi.fn();
  render(GenusPlace, { genus: 'Athymodes', askFamily: true, onChange });

  const families = screen.getByRole('group', { name: 'Family' });
  const radios = await within(families).findAllByRole('radio');
  expect(radios.map((r) => r.closest('label').textContent.trim())).toEqual(['NymphalidaeBrush-footed Butterflies', 'Riodinidae']);
  expect(last(onChange)).toEqual({ familyId: null, subfamilyId: null, tribeId: undefined, missing: 'Choose the family for the new genus Athymodes.' });

  await fireEvent.click(radios[0]);
  const subfamilies = await screen.findByRole('group', { name: 'Subfamily' });
  expect(getChildren).toHaveBeenCalledWith('A1');
  await vi.waitFor(() => expect(last(onChange).missing).toBe('Choose the subfamily for the new genus Athymodes.'));
  await fireEvent.click(within(subfamilies).getByRole('radio', { name: 'Limenitidinae' }));

  const tribes = await screen.findByRole('group', { name: 'Tribe' });
  expect(within(tribes).getAllByRole('radio').map((r) => r.closest('label').textContent.trim())).toEqual(['Neptini', 'Limenitidini', 'Not suredirectly under the subfamily']);
  await vi.waitFor(() => expect(last(onChange)).toEqual({
    familyId: 'A1', subfamilyId: 'A40', tribeId: undefined, missing: 'Choose the tribe for the new genus Athymodes, or Not sure.',
  }));
  await fireEvent.click(within(tribes).getByRole('radio', { name: /^Not sure/ }));
  expect(last(onChange)).toEqual({ familyId: 'A1', subfamilyId: 'A40', tribeId: null, missing: '' });
  await fireEvent.click(within(tribes).getByRole('radio', { name: 'Neptini' }));
  expect(last(onChange)).toEqual({ familyId: 'A1', subfamilyId: 'A40', tribeId: 'A41', missing: '' });

  // Another subfamily, without tribes: nothing more to ask; another family starts over.
  await fireEvent.click(within(subfamilies).getByRole('radio', { name: 'Danainae' }));
  await vi.waitFor(() => expect(last(onChange)).toEqual({ familyId: 'A1', subfamilyId: 'A50', tribeId: null, missing: '' }));
  expect(screen.queryByRole('group', { name: 'Tribe' })).toBeNull();
  await fireEvent.click(radios[1]);
  await vi.waitFor(() => expect(last(onChange)).toEqual({ familyId: 'A2', subfamilyId: null, tribeId: null, missing: '' }));
  expect(screen.queryByRole('group', { name: 'Subfamily' })).toBeNull();
});

test('a family given (not asked) is shown, and its subfamilies asked; a family and subfamily set before are chosen', async () => {
  const onChange = vi.fn();
  render(GenusPlace, { genus: 'Athymodes', family: { id: 'A1', name: 'Nymphalidae', common: null }, familyId: 'A1', subfamilyId: 'A40', onChange });

  expect(screen.queryByRole('group', { name: 'Family' })).toBeNull();
  expect(screen.getByText('Nymphalidae')).toBeTruthy();
  const subfamilies = await screen.findByRole('group', { name: 'Subfamily' });
  expect(within(subfamilies).getByRole('radio', { name: 'Limenitidinae' }).checked).toBe(true);
  await screen.findByRole('group', { name: 'Tribe' });
  expect(last(onChange).missing).toBe('Choose the tribe for the new genus Athymodes, or Not sure.');
});

test('while the library is unplaced only the family is asked', async () => {
  const onChange = vi.fn();
  render(GenusPlace, { genus: 'Athymodes', askFamily: true, familyOnly: true, familyId: 'A1', onChange });
  await screen.findAllByRole('radio');
  expect(screen.getByRole('radio', { name: /Nymphalidae/ }).checked).toBe(true);
  expect(last(onChange)).toEqual({ familyId: 'A1', subfamilyId: null, tribeId: null, missing: '' });
  expect(screen.queryByRole('group', { name: 'Subfamily' })).toBeNull();
  expect(getChildren).toHaveBeenCalledTimes(1);
});

test('a list that can\'t be read says why, with Retry, and is not taken for an empty one', async () => {
  getChildren.mockImplementation(async (id) => {
    if (id === 'A1') throw new Error('Butterfly Atlas could not reach its service.');
    return children[id] ?? [];
  });
  const onChange = vi.fn();
  render(GenusPlace, { genus: 'Athymodes', askFamily: true, familyId: 'A1', onChange });

  expect(await screen.findByText('The subfamilies couldn’t be loaded: Butterfly Atlas could not reach its service.')).toBeTruthy();
  expect(last(onChange).missing).toBe('The subfamilies couldn’t be loaded. Choose Retry.');
  // Retry keeps the problem and its button (focus with it), "Retrying…", until the answer; then focus goes to the list.
  let answer;
  getChildren.mockImplementation((id) => (id === 'A1' ? new Promise((resolve) => { answer = resolve; }) : Promise.resolve(children[id] ?? [])));
  const retry = screen.getByRole('button', { name: 'Retry' });
  retry.focus();
  await fireEvent.click(retry);
  expect(retry.textContent).toBe('Retrying…');
  expect(retry.getAttribute('aria-disabled')).toBe('true');
  await fireEvent.click(retry);
  expect(getChildren.mock.calls.filter(([id]) => id === 'A1')).toHaveLength(2);
  answer(children.A1);
  const subfamilies = await screen.findByRole('group', { name: 'Subfamily' });
  await vi.waitFor(() => expect(document.activeElement).toBe(within(subfamilies).getAllByRole('radio')[0]));
  expect(last(onChange).missing).toBe('Choose the subfamily for the new genus Athymodes.');
});

test('each radio is named by its taxon (and common name), never by its id', async () => {
  getChildren.mockImplementation(async (id) => (id === 'A1'
    ? [{ ...card('A40', 'subfamily', 'Limenitidinae'), common: 'Admirals and Allies' }]
    : id === 'A40' ? [card('A41', 'tribe', 'Neptini')] : children[id] ?? []));
  render(GenusPlace, { genus: 'Athymodes', askFamily: true, familyId: 'A1', subfamilyId: 'A40', onChange: vi.fn() });
  const radios = [
    await screen.findByRole('radio', { name: 'Nymphalidae, Brush-footed Butterflies' }),
    await screen.findByRole('radio', { name: 'Riodinidae' }),
    await screen.findByRole('radio', { name: 'Limenitidinae, Admirals and Allies' }),
    await screen.findByRole('radio', { name: 'Neptini' }),
    await screen.findByRole('radio', { name: 'Not sure, directly under the subfamily' }),
  ];
  for (const radio of radios) expect(radio.getAttribute('aria-label')).toBeTruthy();
  expect(radios[2].value).toBe('A40');
});
