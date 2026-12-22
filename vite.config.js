import fs from 'node:fs';
import path from 'node:path';
import { defineConfig } from 'vite';
import tailwindcss from '@tailwindcss/vite';

const repositoryName = process.env.GITHUB_REPOSITORY?.split('/')[1];

function publishSeasonDataPlugin() {
  return {
    name: 'publish-season-data',
    closeBundle() {
      const dataDir = path.resolve(process.cwd(), 'data');
      const outDir = path.resolve(process.cwd(), 'dist', 'data');
      if (!fs.existsSync(dataDir)) return;

      fs.mkdirSync(outDir, { recursive: true });
      const files = fs.readdirSync(dataDir)
        .filter((file) => /^\d{4}\.json$/i.test(file))
        .sort((a, b) => b.localeCompare(a));

      for (const file of files) {
        fs.copyFileSync(path.join(dataDir, file), path.join(outDir, file));
      }

      const years = files.map((file) => file.replace(/\.json$/i, ''));
      fs.writeFileSync(
        path.join(outDir, 'index.json'),
        JSON.stringify({ years, updatedAt: new Date().toISOString() }, null, 2) + '\n',
      );
    },
  };
}

export default defineConfig({
  plugins: [tailwindcss(), publishSeasonDataPlugin()],
  base: process.env.GITHUB_ACTIONS && repositoryName ? `/${repositoryName}/` : '/',
});
