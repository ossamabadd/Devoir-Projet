import Keycloak from 'keycloak-js';
import { HttpInterceptorFn } from '@angular/common/http';
import { from, switchMap } from 'rxjs';

export const auth = new Keycloak({
  url: 'http://127.0.0.1:8180',
  realm: 'ebank',
  clientId: 'ebank-angular',
});

export const advisor = () => auth.hasRealmRole('CONSEILLER');
export const client = () => auth.hasRealmRole('CLIENT');
export const signOut = () => auth.logout({ redirectUri: location.origin + '/' });

export const bearer: HttpInterceptorFn = (request, next) => {
  if (!request.url.startsWith('/api/')) return next(request);
  return from(auth.updateToken(30).catch(async () => {
    await auth.login();
    throw new Error('Session expirée');
  })).pipe(switchMap(() => next(request.clone({ setHeaders: { Authorization: 'Bearer ' + auth.token } }))));
};
