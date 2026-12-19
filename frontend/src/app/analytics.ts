import { Component, inject, signal } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { FormsModule } from '@angular/forms';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { catchError, exhaustMap, of, timer } from 'rxjs';
import { Bank, amount, typeName } from './bank';
import { BankStatus } from './accounts';

interface Total { accountId: string; day: string; count: number; debits: number; credits: number }

@Component({
  imports: [FormsModule, BankStatus],
  template: `
    <section class="page">
      <div class="heading"><div><p class="eyebrow">Espace conseiller</p><h1>Opérations</h1></div>
        <button class="primary" (click)="open.set(!open())">{{ open() ? 'Fermer' : 'Nouvelle opération' }}</button>
      </div>
      <bank-status />
      @if (open()) {
        <form class="panel form loan-form" #form="ngForm" (ngSubmit)="form.valid && save()">
          <label>Compte
            <select required name="account" [(ngModel)]="account">
              <option value="" disabled>Choisir un compte</option>
              @for (a of bank.accounts(); track a.id) {
                <option [value]="a.id">{{ owner(a.id) }} · {{ typeName(a.type) }} · {{ a.id.slice(0,8) }} · {{ amount(a.balance) }} MAD</option>
              }
            </select>
          </label>
          <div class="form-row">
            <label>Opération<select name="type" [(ngModel)]="type"><option value="CREDIT">Crédit</option><option value="DEBIT">Débit</option></select></label>
            <label>Montant (MAD)<input name="value" type="number" required min="0.01" step="0.01" max="999999999999.99" [(ngModel)]="value" /></label>
          </div>
          <button class="primary" [disabled]="sending() || form.invalid">Enregistrer l’opération</button>
        </form>
      }
      @if (message()) { <p class="notice" role="status">{{ message() }}</p> }
      <div class="range">
        <label>Du <input type="date" [(ngModel)]="from" [max]="to" /></label>
        <label>au <input type="date" [(ngModel)]="to" [min]="from" /></label>
        <select aria-label="Filtrer par compte" [(ngModel)]="filter">
          <option value="">Tous les comptes</option>
          @for (a of bank.accounts(); track a.id) {
            <option [value]="a.id">{{ owner(a.id) }} · {{ a.id.slice(0,8) }}</option>
          }
        </select>
      </div>
      @if (error()) { <p class="notice error">Statistiques indisponibles. Vérifiez la période ou réessayez dans un instant.</p> }
      <div class="panel directory">
        <div class="panel-head"><h2>Activité par compte et par jour</h2>
          @if (!error() && loaded()) { <span class="live">Actualisation automatique</span> }
        </div>
        <div class="table-wrap">
          <table class="activity-table"><thead><tr><th>Jour (UTC)</th><th>Compte</th><th>Opérations</th><th>Débits (MAD)</th><th>Crédits (MAD)</th></tr></thead>
            <tbody>
              @for (row of rows(); track row.accountId + row.day) {
                <tr><td>{{ row.day }}</td><td>{{ owner(row.accountId) }} · {{ row.accountId.slice(0,8) }}</td>
                  <td>{{ row.count }}</td><td>{{ amount(row.debits) }}</td><td>{{ amount(row.credits) }}</td></tr>
              } @empty {
                <tr><td colspan="5" class="empty">{{ loaded() ? 'Aucune opération sur cette période.' : 'Chargement…' }}</td></tr>
              }
            </tbody>
          </table>
        </div>
      </div>
    </section>`,
})
export class Analytics {
  readonly bank = inject(Bank);
  private readonly api = inject(HttpClient);
  readonly rows = signal<Total[]>([]);
  readonly error = signal(false);
  readonly loaded = signal(false);
  readonly open = signal(false);
  readonly sending = signal(false);
  readonly message = signal('');
  readonly amount = amount;
  readonly typeName = typeName;
  account = '';
  type = 'CREDIT';
  value: number | null = null;
  filter = '';
  from = '';
  to = '';

  constructor() {
    timer(0, 2500).pipe(exhaustMap(() => {
      const params: Record<string, string> = {};
      if (this.from) params['from'] = this.from;
      if (this.to) params['to'] = this.to;
      if (this.filter) params['accountId'] = this.filter;
      return this.api.get<Total[]>('/api/analytics', { params }).pipe(catchError(() => of(null)));
    }), takeUntilDestroyed()).subscribe(data => {
      this.error.set(!data);
      if (data) { this.loaded.set(true); this.rows.set(data); }
    });
  }

  owner(id: string) {
    const account = this.bank.accounts().find(a => a.id === id);
    return account && this.bank.owners().get(account.customerId)?.name || 'Compte';
  }

  save() {
    if (this.sending()) return;
    this.sending.set(true);
    this.api.post('/api/accounts/' + this.account + '/operations', { type: this.type, amount: this.value })
      .subscribe({
        next: () => {
          this.message.set('Opération enregistrée. Les statistiques seront actualisées automatiquement.');
          this.bank.refresh();
          this.sending.set(false);
          this.value = null;
          this.open.set(false);
        },
        error: () => { this.sending.set(false); this.message.set('Opération refusée. Vérifiez le solde et le montant.'); },
      });
  }
}
