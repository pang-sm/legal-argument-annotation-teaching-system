<script setup lang="ts">
defineProps<{ name: string }>()
const icons: Record<string, string> = {
  pen: 'M4 16 16 4l4 4L8 20l-5 1zM13 7l4 4M4 16l4 4',
  scale: 'M12 3v17M6 21h12M3 7h18M6 7l-4 8q4 4 8 0zm12 0-4 8q4 4 8 0z',
  home: 'M3 10 12 3l9 7v11H3Z M9 21v-8h6v8',
  list: 'M5 4h14v17H5Z M8 9h8M8 13h8M8 17h5',
  book: 'M6 3h13v18H6Q2 18 6 16h13M9 8h6',
  edu: 'M12 6Q7 2 2 5v15q5-3 10 0 5-3 10 0V5q-5-3-10 1v14',
  layers: 'M4 4h16v16H4Z M10 8l6 4-6 4Z',
  file: 'M5 3h10l4 4v14H5z M12 10v7M8.5 13.5h7',
  users: 'M16 8a4 4 0 1 1-8 0 4 4 0 0 1 8 0ZM4 21a8 7 0 0 1 16 0',
  archive: 'M3 4h18v5H3z M5 9v12h14V9M10 13h4',
  check: 'M3 20h18M6 16V9M12 16V4M18 16v-5',
  save: 'M6 3h12v18l-6-4-6 4z',
  menu: 'M2 3h20v18H2ZM9 3v18m4-12 3 3-3 3',
  exit: 'M10 3H4v18h6m-1-9h12m-5-5 5 5-5 5',
  search: 'M17 10a7 7 0 1 1-14 0 7 7 0 0 1 14 0Zm-2 5 6 6',
}
</script>

<template>
  <svg viewBox="0 0 24 24" width="21" height="21" fill="none" stroke="currentColor"
    stroke-width="1.55" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
    <path :d="icons[name]" />
  </svg>
</template>
