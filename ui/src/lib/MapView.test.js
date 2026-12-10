import { fireEvent, render, screen } from '@testing-library/svelte';
import { beforeEach, expect, test, vi } from 'vitest';
import MapView from './MapView.svelte';
import { getTree } from './api.js';

vi.mock('./api.js', () => ({ getTree: vi.fn() }));

const species = (id, name, common, got) => ({
  id, rank: 'species', name, common, family: 'Nymphalidae', species: { got, total: 1 }, children: [],
});
const tree = {
  id: 'G:butterflies', rank: 'group', name: 'Butterflies', common: null, family: null, species: { got: 1, total: 2 },
  children: [{
    id: 'A1', rank: 'family', name: 'Nymphalidae', common: 'Brush-footed Butterflies', family: 'Nymphalidae',
    species: { got: 1, total: 2 },
    children: [species('A5', 'Danaus chrysippus', 'Plain Tiger', 1), species('A6', 'Danaus genutia', 'Striped Tiger', 0)],
  }],
};

beforeEach(() => {
  vi.resetAllMocks();
  getTree.mockResolvedValue(tree);
});

test('draws a circle for every taxon and labels the level in focus', async () => {
  const { container } = render(MapView, { focusId: 'G:butterflies' });

  expect(await screen.findByRole('img', { name: /Map of the butterfly tree/ })).toBeTruthy();
  expect(container.querySelectorAll('circle')).toHaveLength(4);
  expect(container.querySelector('circle[data-id="A5"]').classList.contains('got')).toBe(true);
  expect(container.querySelector('circle[data-id="A6"]').classList.contains('got')).toBe(false);
  expect([...container.querySelectorAll('text')].map((t) => t.textContent)).toEqual(['Nymphalidae']);
});

test('opens a species when its circle is clicked', async () => {
  const { container } = render(MapView, { focusId: 'A1' });
  await screen.findByRole('img', { name: /Map of the butterfly tree/ });

  await fireEvent.click(container.querySelector('circle[data-id="A5"]'));

  expect(window.location.hash).toBe('#/species/A5');
});

test('zooms into a group and reports the new focus', async () => {
  const onFocus = vi.fn();
  const { container } = render(MapView, { focusId: 'G:butterflies', onFocus });
  await screen.findByRole('img', { name: /Map of the butterfly tree/ });

  await fireEvent.click(container.querySelector('circle[data-id="A1"]'));

  expect(onFocus).toHaveBeenCalledWith(expect.objectContaining({ id: 'A1' }));
  expect([...container.querySelectorAll('text')].map((t) => t.textContent)).toEqual(['Plain Tiger', 'Striped Tiger']);
});

test('clicking a species from the top level zooms one level, into its family', async () => {
  window.location.hash = '';
  const onFocus = vi.fn();
  const { container } = render(MapView, { focusId: 'G:butterflies', onFocus });
  await screen.findByRole('img', { name: /Map of the butterfly tree/ });

  await fireEvent.click(container.querySelector('circle[data-id="A5"]'));

  expect(onFocus).toHaveBeenCalledWith(expect.objectContaining({ id: 'A1' }));
  expect(window.location.hash).toBe('');
});

test('clicking the focused circle zooms back out', async () => {
  const onFocus = vi.fn();
  const { container } = render(MapView, { focusId: 'A1', onFocus });
  await screen.findByRole('img', { name: /Map of the butterfly tree/ });

  await fireEvent.click(container.querySelector('circle[data-id="A1"]'));

  expect(onFocus).toHaveBeenCalledWith(expect.objectContaining({ id: 'G:butterflies' }));
});

test('custom species and custom genera are marked: their circles carry the custom mark, and their titles say so', async () => {
  getTree.mockResolvedValue({
    ...tree,
    children: [{
      ...tree.children[0],
      children: [
        species('A5', 'Danaus chrysippus', 'Plain Tiger', 1),
        { id: 'U7', rank: 'genus', name: 'Athymodes', common: null, family: 'Nymphalidae', source: 'manual', species: { got: 1, total: 1 },
          children: [{ ...species('U8', 'Athymodes nana', null, 1), source: 'manual' }] },
      ],
    }],
  });
  const { container } = render(MapView, { focusId: 'A1' });
  await screen.findByRole('img', { name: /Map of the butterfly tree/ });

  expect([...container.querySelectorAll('circle.custom')].map((c) => c.dataset.id)).toEqual(['U7', 'U8']);
  expect(container.querySelector('circle[data-id="U8"] title').textContent).toBe('Athymodes nana · custom · photographed');
  expect(container.querySelector('circle[data-id="U7"] title').textContent).toBe('Athymodes · custom · 1 of 1 photographed');
  expect(container.querySelector('circle[data-id="A5"] title').textContent).toBe('Plain Tiger (Danaus chrysippus) · photographed');
});

test('a custom circle carries a second, outer ring of its own (not a dashed outline like a species still to find), which takes no clicks', async () => {
  getTree.mockResolvedValue({
    ...tree,
    children: [{
      ...tree.children[0],
      children: [species('A6', 'Danaus genutia', 'Striped Tiger', 0), { ...species('U8', 'Danaus nana', null, 0), source: 'manual' }],
    }],
  });
  const { container } = render(MapView, { focusId: 'A1' });
  await screen.findByRole('img', { name: /Map of the butterfly tree/ });

  const rings = [...container.querySelectorAll('circle.cmark')];
  expect(rings.map((c) => c.dataset.for)).toEqual(['U8']);
  const own = container.querySelector('circle[data-id="U8"]');
  expect([rings[0].getAttribute('cx'), rings[0].getAttribute('cy')]).toEqual([own.getAttribute('cx'), own.getAttribute('cy')]);
  expect(Number(rings[0].getAttribute('r'))).toBeGreaterThan(Number(own.getAttribute('r')));
  expect(rings[0].getAttribute('aria-hidden')).toBe('true');
  expect(container.querySelectorAll('circle[data-id]')).toHaveLength(4);
});
