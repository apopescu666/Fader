'use strict';

export function specKey(spec) {
  if (!spec) return '';
  switch (spec.kind) {
    case 'favorites': return 'favorites';
    case 'recent': return 'recent';
    case 'custom': return 'custom';
    case 'popular': return 'popular';
    case 'country': return `country:${spec.code}:${spec.name}`;
    case 'genre': return `genre:${spec.tag}`;
    case 'search': return `search:${spec.text}`;
    default: return spec.kind;
  }
}

export function specTitle(spec) {
  switch (spec?.kind) {
    case 'favorites': return 'Favorites';
    case 'recent': return 'Recently Played';
    case 'custom': return 'My Stations';
    case 'popular': return 'Popular Stations';
    case 'country': return spec.name || 'Country';
    case 'genre': return titleCase(spec.tag || 'Genre');
    case 'search': return spec.text ? `Search: ${spec.text}` : 'Search Stations';
    default: return 'Radio';
  }
}

export function specOrigin(spec) {
  switch (spec?.kind) {
    case 'favorites': return 'favorites';
    case 'recent': return 'recent';
    case 'custom': return 'custom';
    case 'popular': return 'popular';
    case 'country': return 'country';
    case 'genre': return 'genre';
    case 'search': return 'search';
    default: return 'other';
  }
}

export function specIsLocal(spec) {
  return ['favorites', 'recent', 'custom'].includes(spec?.kind);
}

export function specSupportsPaging(spec) {
  return ['country', 'genre', 'search'].includes(spec?.kind);
}

export function titleCase(value) {
  return String(value || '').replace(/\b\w/g, (char) => char.toUpperCase());
}

export function routeToStorage(route) {
  if (!route) return '';
  if (route.kind === 'home') return 'home';
  if (route.kind === 'station') return 'station';
  if (route.kind === 'facets') return `facets:${route.facet}`;
  if (route.kind === 'list') {
    const spec = route.spec;
    switch (spec.kind) {
      case 'favorites': return 'list:favorites';
      case 'recent': return 'list:recent';
      case 'custom': return 'list:custom';
      case 'popular': return 'list:popular';
      case 'country': return `list:country:${encodeURIComponent(spec.code)}:${encodeURIComponent(spec.name || '')}`;
      case 'genre': return `list:genre:${encodeURIComponent(spec.tag || '')}`;
      case 'search': return `list:search:${encodeURIComponent(spec.text || '')}`;
      default: return 'home';
    }
  }
  return 'home';
}

export function storageToRoute(raw) {
  if (!raw) return null;
  if (raw === 'home') return { kind: 'home' };
  if (raw === 'station') return { kind: 'station', station: null };
  if (raw === 'facets:countries') return { kind: 'facets', facet: 'countries' };
  if (raw === 'facets:genres') return { kind: 'facets', facet: 'genres' };
  if (!raw.startsWith('list:')) return null;
  const parts = raw.slice('list:'.length).split(':');
  switch (parts[0]) {
    case 'favorites': return { kind: 'list', spec: { kind: 'favorites' } };
    case 'recent': return { kind: 'list', spec: { kind: 'recent' } };
    case 'custom': return { kind: 'list', spec: { kind: 'custom' } };
    case 'popular': return { kind: 'list', spec: { kind: 'popular' } };
    case 'country':
      return parts.length >= 2
        ? { kind: 'list', spec: { kind: 'country', code: decodeURIComponent(parts[1]), name: decodeURIComponent(parts[2] || '') } }
        : null;
    case 'genre':
      return parts.length >= 2
        ? { kind: 'list', spec: { kind: 'genre', tag: decodeURIComponent(parts[1]) } }
        : null;
    case 'search':
      return parts.length >= 2
        ? { kind: 'list', spec: { kind: 'search', text: decodeURIComponent(parts[1]) } }
        : null;
    default: return null;
  }
}

export function emptyListState(spec, initialSearch = '') {
  return {
    spec,
    key: specKey(spec),
    stations: [],
    searchText: initialSearch,
    appliedSearch: initialSearch,
    sort: 'popularity',
    page: 0,
    hasMore: false,
    loading: false,
    loadingMore: false,
    error: null,
    loaded: false,
    request: 0,
    searchTimer: null,
  };
}
