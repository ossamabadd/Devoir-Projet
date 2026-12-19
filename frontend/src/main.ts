import { bootstrapApplication } from '@angular/platform-browser';
import { auth, advisor, client, bearer, signOut } from './app/auth';
import { Credits } from './app/credits';
import { Analytics } from './app/analytics';
import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { Component } from '@angular/core';
import {
  provideRouter,
  RouterLink,
  RouterLinkActive,
  RouterOutlet,
  withHashLocation,
  withInMemoryScrolling,
} from '@angular/router';
import { Accounts, Customers, NewAccount, Detail } from './app/accounts';
import { Assistant } from './app/assistant';
import { Icon } from './app/icons';

@Component({
  selector: 'bank-app',
  imports: [RouterOutlet, RouterLink, RouterLinkActive, Icon],
  template: `
    <aside class="sidebar">
      <a routerLink="/credit" class="brand" aria-label="Accueil Ebank">
        <span class="brand-symbol" aria-hidden="true"><i></i><i></i><i></i></span>
        <span>Ebank<span class="brand-dot">.</span></span>
      </a>
      <nav aria-label="Navigation principale">
        <a routerLink="/credit" routerLinkActive="active" ariaCurrentWhenActive="page">
          <bank-icon name="credit" /> Crédits
        </a>
        @if (advisor()) {
        <a routerLink="/analytics" routerLinkActive="active"><bank-icon name="chart" /> Opérations</a>
        <a routerLink="/accounts" routerLinkActive="active" ariaCurrentWhenActive="page">
          <bank-icon name="wallet" /> Comptes
        </a>
        <a routerLink="/customers" routerLinkActive="active" ariaCurrentWhenActive="page">
          <bank-icon name="users" /> Clients
        </a>
        <a routerLink="/chat" routerLinkActive="active" ariaCurrentWhenActive="page">
          <bank-icon name="spark" /> Assistant
        </a>
        }
      </nav>
      <div class="workspace">
        <span>{{ username }}<small>{{ advisor() ? 'Conseiller' : 'Client' }}</small></span>
        <button type="button" class="logout" (click)="signOut()">Déconnexion</button>
      </div>
    </aside>
    <main>
      <router-outlet />
    </main>
  `,
})
class App {
  readonly username = auth.tokenParsed?.['preferred_username'];
  readonly advisor = advisor;
  readonly signOut = signOut;
}

async function start() {
  await auth.init({ onLoad: 'login-required', pkceMethod: 'S256', responseMode: 'query',
    checkLoginIframe: false, redirectUri: location.origin + '/' });
  if (!auth.authenticated) return;
  if (!advisor() && !client()) throw new Error('Accès refusé');

  await bootstrapApplication(App, {
    providers: [
      provideHttpClient(withInterceptors([bearer])),
      provideRouter(
        [
          { path: 'credit', component: Credits, title: 'Crédits · Ebank' },
          { path: 'analytics', canActivate: [advisor], component: Analytics, title: 'Opérations · Ebank' },
          { path: 'accounts/new', canActivate: [advisor], component: NewAccount, title: 'Ouvrir un compte · Ebank' },
          { path: 'accounts/:id', canActivate: [advisor], component: Detail, title: 'Détail du compte · Ebank' },
          { path: 'accounts', canActivate: [advisor], component: Accounts, title: 'Comptes · Ebank' },
          { path: 'customers', canActivate: [advisor], component: Customers, title: 'Clients · Ebank' },
          { path: 'chat', canActivate: [advisor], component: Assistant, title: 'Assistant · Ebank' },
          { path: '**', redirectTo: 'credit' },
        ],
        withHashLocation(),
        withInMemoryScrolling({ scrollPositionRestoration: 'enabled' }),
      ),
    ],
  });
}
start().catch(() => {
  const host = document.querySelector('bank-app')!;
  host.innerHTML = '<section class="page"><h1>Ebank</h1><p class="notice error">Connexion impossible. Vérifiez votre accès et le serveur Keycloak.</p><a href="/">Réessayer</a></section>';
});
